package uk.co.ogauthority.pwa.features.filemanagement.s3;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.sync.ResponseTransformer;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.paginators.ListObjectsV2Iterable;
import software.amazon.awssdk.utils.Validate;
import uk.co.ogauthority.pwa.exception.PwaEntityNotFoundException;

@Service
public class PwaS3FileService {

  private final S3Client s3;

  public PwaS3FileService(S3Client s3) {
    this.s3 = s3;
  }

  public void verifyBucketOrThrow(String bucket) throws PwaEntityNotFoundException {
    try {
      Validate.notEmpty(bucket, "The bucket name must not be null or an empty string.", "");
      s3.headBucket(r -> r.bucket(bucket));
    } catch (NoSuchBucketException e) {
      throw new PwaEntityNotFoundException("Bucket %s does not exist".formatted(bucket));
    }
  }

  public InputStream downloadFile(String bucket, String key) throws PwaEntityNotFoundException {
    try {
      GetObjectRequest objectRequest = GetObjectRequest
          .builder()
          .key(key)
          .bucket(bucket)
          .build();

      return s3.getObject(objectRequest, ResponseTransformer.toInputStream());
    } catch (NoSuchKeyException e) {
      throw new PwaEntityNotFoundException("File with key %s does not exist".formatted(key));
    }
  }

  public List<S3File> listS3Files(String bucket) throws IOException {
    try {
      ListObjectsV2Request listReq = ListObjectsV2Request.builder()
          .bucket(bucket)
          .maxKeys(1000)
          .build();

      ListObjectsV2Iterable listRes = s3.listObjectsV2Paginator(listReq);

      return listRes.stream()
          .flatMap(r -> r.contents().stream())
          .map(content -> new S3File(content.key(), content.size()))
          .toList();

    } catch (S3Exception e) {
      throw new IOException("Failed to retrieve S3 files", e);
    }
  }
}
