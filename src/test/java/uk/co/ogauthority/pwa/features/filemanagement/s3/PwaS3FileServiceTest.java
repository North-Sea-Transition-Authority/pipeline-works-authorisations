package uk.co.ogauthority.pwa.features.filemanagement.s3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.ResponseTransformer;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.s3.paginators.ListObjectsV2Iterable;
import uk.co.ogauthority.pwa.exception.PwaEntityNotFoundException;

@ExtendWith(MockitoExtension.class)
class PwaS3FileServiceTest {

  @Mock
  private S3Client s3;

  private PwaS3FileService pwaS3FileService;

  @BeforeEach
  void setUp() {
    pwaS3FileService = new PwaS3FileService(s3);
  }

  @Test
  void verifyBucketOrThrow() {
    assertThatNoException().isThrownBy(() -> pwaS3FileService.verifyBucketOrThrow("test"));
  }

  @Test
  void verifyBucketOrThrow_bucketDoesNotExist() {
    doThrow(NoSuchBucketException.builder().message("not found").build())
        .when(s3).headBucket(any(Consumer.class));

    assertThatExceptionOfType(PwaEntityNotFoundException.class)
        .isThrownBy(() -> pwaS3FileService.verifyBucketOrThrow("test"));
  }

  @Test
  void verifyBucketOrThrow_emptyBucketName() {
    assertThatExceptionOfType(IllegalArgumentException.class)
        .isThrownBy(() -> pwaS3FileService.verifyBucketOrThrow(""));
  }

  @Test
  void downloadFile() throws PwaEntityNotFoundException {
    var fileContent = "file-content".getBytes();
    var responseStream = new ResponseInputStream<>(GetObjectResponse.builder().build(), new ByteArrayInputStream(fileContent));

    when(s3.getObject(any(GetObjectRequest.class), any(ResponseTransformer.class))).thenReturn(responseStream);

    var inputStream = pwaS3FileService.downloadFile("bucket", "key");

    assertThat(inputStream).hasSameContentAs(new ByteArrayInputStream(fileContent));
  }

  @Test
  void downloadFile_downloadFailed() {
    when(s3.getObject(any(GetObjectRequest.class), any(ResponseTransformer.class)))
        .thenThrow(NoSuchKeyException.builder().message("not found").build());

    assertThatExceptionOfType(PwaEntityNotFoundException.class)
        .isThrownBy(() -> pwaS3FileService.downloadFile("bucket", "key"));
  }

  @Test
  void listS3Files() throws IOException {
    var s3Object1 = S3Object.builder().key("key1").size(1L).build();
    var s3Object2 = S3Object.builder().key("key2").size(2L).build();

    var response = ListObjectsV2Response.builder()
        .contents(s3Object1, s3Object2)
        .isTruncated(false)
        .build();

    when(s3.listObjectsV2Paginator(any(ListObjectsV2Request.class)))
        .thenReturn(new ListObjectsV2Iterable(s3, ListObjectsV2Request.builder().bucket("bucket").build()));
    when(s3.listObjectsV2(any(ListObjectsV2Request.class))).thenReturn(response);

    var s3File1 = new S3File("key1", 1L);
    var s3File2 = new S3File("key2", 2L);

    assertThat(pwaS3FileService.listS3Files("bucket")).containsExactly(s3File1, s3File2);
  }

  @Test
  void listFiles_error() {
    when(s3.listObjectsV2Paginator(any(ListObjectsV2Request.class)))
        .thenThrow(S3Exception.builder().message("failed to list").build());

    assertThatExceptionOfType(IOException.class)
        .isThrownBy(() -> pwaS3FileService.listS3Files("bucket"));
  }
}
