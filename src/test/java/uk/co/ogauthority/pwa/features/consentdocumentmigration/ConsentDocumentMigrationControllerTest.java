package uk.co.ogauthority.pwa.features.consentdocumentmigration;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.web.servlet.mvc.method.annotation.MvcUriComponentsBuilder.on;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import uk.co.ogauthority.pwa.controller.AbstractControllerTest;
import uk.co.ogauthority.pwa.controller.PwaMvcTestConfiguration;
import uk.co.ogauthority.pwa.exception.PwaEntityNotFoundException;
import uk.co.ogauthority.pwa.mvc.ReverseRouter;

@ActiveProfiles("devtools")
@WebMvcTest(ConsentDocumentMigrationController.class)
@Import(PwaMvcTestConfiguration.class)
class ConsentDocumentMigrationControllerTest extends AbstractControllerTest {

  @MockBean
  private ConsentDocumentMigrationService consentDocumentMigrationService;

  @Test
  void verify() throws Exception {
    mockMvc.perform(get(ReverseRouter.route(on(ConsentDocumentMigrationController.class).verify())))
        .andExpect(status().isOk());

    Mockito.verify(consentDocumentMigrationService).verify();
  }

  @Test
  void verify_failed() throws Exception {
    doThrow(new PwaEntityNotFoundException("Bucket pwa-migration does not exist")).when(consentDocumentMigrationService).verify();

    mockMvc.perform(get(ReverseRouter.route(on(ConsentDocumentMigrationController.class).verify())))
        .andExpect(status().is5xxServerError());
  }

  @Test
  void migrate() throws Exception {
    when(consentDocumentMigrationService.migrate()).thenReturn(false);

    mockMvc.perform(get(ReverseRouter.route(on(ConsentDocumentMigrationController.class).migrate(null))))
        .andExpect(status().isOk());

    Mockito.verify(consentDocumentMigrationService).migrate();
  }

  @Test
  void migrate_incompleteMigration_recallEndpoint() throws Exception {
    when(consentDocumentMigrationService.migrate()).thenReturn(true);

    mockMvc.perform(get(ReverseRouter.route(on(ConsentDocumentMigrationController.class).migrate(null))))
        .andExpect(status().is3xxRedirection());

    Mockito.verify(consentDocumentMigrationService).migrate();
  }

  @Test
  void migrate_failed() throws Exception {
    doThrow(new PwaEntityNotFoundException("")).when(consentDocumentMigrationService).migrate();

    mockMvc.perform(get(ReverseRouter.route(on(ConsentDocumentMigrationController.class).migrate(null))))
        .andExpect(status().is5xxServerError());
  }
}