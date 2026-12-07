package com.quadrofleet.web;

import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MainHandlerTest {

    private final Server server = new Server();
    private final ServerConnector connector = new ServerConnector(server);

    static Stream<String> assetPaths() {
        return MainHandler.ASSETS.keySet().stream();
    }

    @BeforeEach
    void startServer() throws Exception {
        server.addConnector(connector);
        server.setHandler(new MainHandler());
        server.start();
    }

    @AfterEach
    void stopServer() throws Exception {
        server.stop();
    }

    @ParameterizedTest
    @MethodSource("assetPaths")
    void servesAssetFromTheClasspath(String path) throws Exception {
        HttpResponse<byte[]> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + connector.getLocalPort() + path)).build(),
                HttpResponse.BodyHandlers.ofByteArray());

        assertEquals(200, response.statusCode());
        assertEquals(MainHandler.ASSETS.get(path).contentType(), response.headers().firstValue("Content-Type").orElseThrow());
        assertTrue(response.body().length > 0);
    }

}
