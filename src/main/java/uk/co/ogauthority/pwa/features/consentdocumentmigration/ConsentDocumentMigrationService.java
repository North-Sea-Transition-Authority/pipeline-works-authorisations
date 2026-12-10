package uk.co.ogauthority.pwa.features.consentdocumentmigration;

import com.google.common.annotations.VisibleForTesting;
import jakarta.transaction.Transactional;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.apache.commons.lang3.tuple.Pair;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import uk.co.fivium.fileuploadlibrary.configuration.FileUploadProperties;
import uk.co.fivium.fileuploadlibrary.core.FileService;
import uk.co.fivium.fileuploadlibrary.core.FileSource;
import uk.co.fivium.fileuploadlibrary.fds.UploadedFileForm;
import uk.co.ogauthority.pwa.config.DevtoolsProperties;
import uk.co.ogauthority.pwa.exception.PwaEntityNotFoundException;
import uk.co.ogauthority.pwa.features.filemanagement.ConsentDocumentFileManagementService;
import uk.co.ogauthority.pwa.features.filemanagement.MultipartFileInputStream;
import uk.co.ogauthority.pwa.features.filemanagement.s3.PwaS3FileService;
import uk.co.ogauthority.pwa.features.filemanagement.s3.S3File;
import uk.co.ogauthority.pwa.model.entity.pwaconsents.PwaConsent;
import uk.co.ogauthority.pwa.service.pwaconsents.PwaConsentService;
import uk.co.ogauthority.pwa.util.StreamUtil;

@Service
@Profile("devtools")
public class ConsentDocumentMigrationService {

  private static final Logger LOGGER = LoggerFactory.getLogger(ConsentDocumentMigrationService.class);
  private static final String EMPTY_ROW = ",,,,,,,,";
  private static final String PDF_FILE_TYPE = "application/pdf";

  private final PwaS3FileService pwaS3FileService;
  private final FileUploadProperties fileUploadProperties;
  private final DevtoolsProperties devtoolsProperties;
  private final DocumentMigrationRecordRepository documentMigrationRecordRepository;
  private final PwaConsentService pwaConsentService;
  private final FileService fileService;
  private final ConsentDocumentFileManagementService consentDocumentFileManagementService;

  public ConsentDocumentMigrationService(
      PwaS3FileService pwaS3FileService,
      FileUploadProperties fileUploadProperties,
      DevtoolsProperties devtoolsProperties,
      DocumentMigrationRecordRepository documentMigrationRecordRepository,
      PwaConsentService pwaConsentService,
      FileService fileService,
      ConsentDocumentFileManagementService consentDocumentFileManagementService
  ) {
    this.pwaS3FileService = pwaS3FileService;
    this.fileUploadProperties = fileUploadProperties;
    this.devtoolsProperties = devtoolsProperties;
    this.documentMigrationRecordRepository = documentMigrationRecordRepository;
    this.pwaConsentService = pwaConsentService;
    this.fileService = fileService;
    this.consentDocumentFileManagementService = consentDocumentFileManagementService;
  }

  @Transactional
  void verify() throws IOException {
    verifyBuckets();
    var csvRows = downloadAndReadCsv();
    verifyFiles(csvRows);
    verifyDestinations();
  }

  private void verifyBuckets() {
    pwaS3FileService.verifyBucketOrThrow(fileUploadProperties.s3().defaultBucket());
    pwaS3FileService.verifyBucketOrThrow(devtoolsProperties.migrationS3Bucket());
  }

  private List<ConsentDocumentCsvRow> downloadAndReadCsv() throws IOException {
    try (InputStream csv = pwaS3FileService.downloadFile(
        devtoolsProperties.migrationS3Bucket(),
        devtoolsProperties.migrationCsvFileKey()
    )) {
      return new BufferedReader(new InputStreamReader(csv)).lines()
          .skip(1) // skip the first row of the csv which contains the column headings
          .filter(line -> !line.equals(EMPTY_ROW))
          .map(this::mapCsvRow)
          .toList();

    } catch (PwaEntityNotFoundException e) {
      throw new PwaEntityNotFoundException("Failed to download CSV file: " + e.getMessage());
    } catch (IOException e) {
      throw new IOException("Failed to read CSV file", e);
    }
  }

  private ConsentDocumentCsvRow mapCsvRow(String line) {
    var row = line.split(",");
    return new ConsentDocumentCsvRow(
        row[0],
        row[1],
        row[2],
        row[3],
        row[4],
        row[5],
        row[6],
        row[7],
        row[8]
    );
  }

  @Transactional
  @VisibleForTesting
  void verifyFiles(List<ConsentDocumentCsvRow> csvRows) throws IOException {
    var fileKeys = getFileKeys();

    var recordMap = documentMigrationRecordRepository.findAll().stream()
        .collect(StreamUtil.toLinkedHashMap(docRecord ->
            Pair.of(docRecord.getConsentDoc(), docRecord.getPwaReference()),
            Function.identity()
        ));

    for (ConsentDocumentCsvRow row : csvRows) {
      var docRecord = recordMap.getOrDefault(Pair.of(row.consentDocument(), row.pwaReference()), new DocumentMigrationRecord());

      var fileName = getFilenameIfDocumentExists(fileKeys, row.consentDocument(), row.pwaReference());

      if (!docRecord.getMigrationSuccessful()) {
        docRecord.setFilename(fileName);
        docRecord.setPwaReference(row.pwaReference());
        docRecord.setFieldName(row.field());
        docRecord.setConsentDoc(row.consentDocument());
        docRecord.setConsentDate(row.consentDate());
        docRecord.setConsentType(cleanseConsentType(row.consentType()));
        docRecord.setIncorrectPwaReference(row.incorrectLocation());
        docRecord.setAction(row.action());
        docRecord.setFileLocated(fileName != null);
        documentMigrationRecordRepository.save(docRecord);
      }
    }
  }

  private List<String> getFileKeys() throws IOException {
    return pwaS3FileService.listS3Files(devtoolsProperties.migrationS3Bucket()).stream()
        .map(S3File::key)
        .toList();
  }

  private String getFilenameIfDocumentExists(List<String> fileKeys, String consentDoc, String pwaReference) {
    if (consentDoc.equals(pwaReference)) {
      return fileKeys.stream()
          .filter(key -> key.contains("PWA Consent Document"))
          .filter(key -> containsCompleteReference(key, consentDoc.replace("/", "-")))
          .findFirst()
          .orElse(null);
    }

    return fileKeys.stream()
        .filter(key -> containsCompleteReference(key, consentDoc.replace("/", "-")))
        .filter(key -> containsCompleteReference(key, pwaReference.replace("/", "-")))
        .findFirst()
        .orElse(null);
  }

  private boolean containsCompleteReference(String filename, String reference) {
    var tokens = filename.split("[()]");
    return Arrays.asList(tokens).contains(reference);
  }

  private String cleanseConsentType(String consentType) {
    return consentType
        .replace("Consent", "")
        .trim();
  }

  @Transactional
  @VisibleForTesting
  void verifyDestinations() {
    var records = documentMigrationRecordRepository.findAllByMigrationSuccessfulIsFalse();

    for (var docRecord : records) {
      var consent = pwaConsentService.getConsentByRecord(docRecord);

      if (consent.isPresent()) {
        docRecord.setDestinationRecordExists(true);
        documentMigrationRecordRepository.save(docRecord);
      }
    }
  }

  boolean migrate() throws IOException {
    var filesToMigrate = documentMigrationRecordRepository.findAllByMigrationSuccessfulIsFalseAndFileLocatedIsTrue();
    var fileSizeMap = getS3FileSizeMap();
    var batchId = UUID.randomUUID();
    LOGGER.info("Migrating {} files (batch id: {})", devtoolsProperties.migrationMaxFilesPerRequest(), batchId);

    int i = 0;

    for (var docRecord : filesToMigrate) {
      if (i >= devtoolsProperties.migrationMaxFilesPerRequest()) {
        break;
      }

      LOGGER.info(
          "Migrating file {} of size {} at index {} (batch id: {})",
          docRecord.getFilename(),
          fileSizeMap.get(docRecord.getFilename()),
          i,
          batchId
      );

      migrateFile(docRecord.getId(), fileSizeMap);

      i++;
    }

    LOGGER.info("Finished migrating {} files (batch id: {})", devtoolsProperties.migrationMaxFilesPerRequest(), batchId);

    // If current batch was at full permitted size, there are still files to migrate and the endpoint should be hit again.
    return i >= devtoolsProperties.migrationMaxFilesPerRequest();
  }

  private Map<String, Long> getS3FileSizeMap() throws IOException {
    return pwaS3FileService.listS3Files(devtoolsProperties.migrationS3Bucket()).stream()
        .collect(StreamUtil.toLinkedHashMap(S3File::key, S3File::size));
  }

  @Transactional
  void migrateFile(
      Integer documentMigrationRecordId,
      Map<String, Long> fileSizeMap
  ) throws IOException {
    var documentMigrationRecord = documentMigrationRecordRepository.findById(documentMigrationRecordId)
        .orElseThrow(() -> new RuntimeException("Cannot find migration record with ID: " + documentMigrationRecordId));

    var pwaConsent = pwaConsentService.getConsentByRecord(documentMigrationRecord)
        .orElseGet(() -> generateDestinationRecord(documentMigrationRecord));

    var fileStream = downloadMigrationFile(documentMigrationRecord.getFilename());

    if (!fileSizeMap.containsKey(documentMigrationRecord.getFilename())) {
      LOGGER.warn("File size for filename %s not found".formatted(documentMigrationRecord.getFilename()));
      return;
    }

    var multipartFileInputStream = new MultipartFileInputStream(
        documentMigrationRecord.getFilename(),
        PDF_FILE_TYPE,
        fileSizeMap.get(documentMigrationRecord.getFilename()),
        fileStream
    );

    var uploadResponse = fileService.upload(builder -> builder
        .withFileSource(FileSource.fromMultipartFile(multipartFileInputStream))
        .build()
    );

    if (uploadResponse.getError() != null) {
      LOGGER.warn("Error uploading file: %s %s".formatted(documentMigrationRecord.getFilename(), uploadResponse.getError()));
      return;
    }

    var uploadedFile = new UploadedFileForm();
    uploadedFile.setFileId(uploadResponse.getFileId());
    uploadedFile.setFileName(documentMigrationRecord.getFilename());
    uploadedFile.setFileDescription("");
    uploadedFile.setFileSize(uploadedFile.getUploadedFileSize());
    uploadedFile.setFileUploadedAt(Instant.now());

    consentDocumentFileManagementService.saveConsentDocument(uploadedFile, pwaConsent);
    pwaConsentService.setFileDownloadable(pwaConsent);

    documentMigrationRecord.setMigrationSuccessful(true);
    documentMigrationRecord.setFileId(uploadedFile.getFileId());
    documentMigrationRecordRepository.save(documentMigrationRecord);

    LOGGER.info("Migrated file {} successfully", documentMigrationRecord.getFilename());
  }

  private PwaConsent generateDestinationRecord(DocumentMigrationRecord documentMigrationRecord) {
    var consent = pwaConsentService.createLegacyConsent(documentMigrationRecord);
    documentMigrationRecord.setDestinationRecordExists(true);
    documentMigrationRecordRepository.save(documentMigrationRecord);

    LOGGER.info("generated destination record for document {}", documentMigrationRecord.getFilename());

    return consent;
  }

  private ByteArrayInputStream downloadMigrationFile(String filename) throws IOException {
    try (var s3Stream = pwaS3FileService.downloadFile(devtoolsProperties.migrationS3Bucket(), filename)) {
      return new ByteArrayInputStream(s3Stream.readAllBytes());
    }
  }
}
