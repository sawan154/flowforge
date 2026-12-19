package io.flowforge.observability;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "management.endpoints.web.exposure.include=health,metrics",
        "flowforge.async.queue-capacity=17"
})
class DispatchMetricsHttpTest {
    @LocalServerPort int port;

    private void verify(String name, double expected) throws Exception {
        var uri = URI.create("http://127.0.0.1:" + port + "/actuator/metrics/" + name);
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).GET().build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), response.body());
        var metric = new ObjectMapper().readTree(response.body());
        assertEquals(name, metric.get("name").asText());
        assertEquals(expected, metric.get("measurements").get(0).get("value").asDouble());
    }

    @Test void exposesCapacity() throws Exception { verify("flowforge.queue.capacity", 17.0); }
    @Test void exposesFreeSlots() throws Exception { verify("flowforge.queue.available", 17.0); }
    @Test void exposesErrorCounter() throws Exception { verify("flowforge.dispatch.errors", 0.0); }
}
