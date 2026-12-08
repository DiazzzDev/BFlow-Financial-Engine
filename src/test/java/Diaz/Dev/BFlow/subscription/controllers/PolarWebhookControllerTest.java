package Diaz.Dev.BFlow.subscription.controllers;

import bflow.subscription.controllers.PolarWebhookController;
import bflow.subscription.services.PolarWebhookService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class PolarWebhookControllerTest {
    @Test
    void forwardsSignedHeadersAndAcknowledgesProcessedWebhook() {
        PolarWebhookService service = mock(PolarWebhookService.class);
        PolarWebhookController controller = new PolarWebhookController(service);

        var response = controller.receive("{}", "evt-1", "123", "v1,sig");

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(service).process("{}", "evt-1", "123", "v1,sig");
    }
}
