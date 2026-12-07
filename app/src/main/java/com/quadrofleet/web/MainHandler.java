package com.quadrofleet.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.quadrofleet.model.map.MapPointList;
import com.quadrofleet.service.FlightConfigService;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.io.Content;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

public class MainHandler extends Handler.Abstract {

    record Asset(String resource, String contentType) {
    }

    static final Map<String, Asset> ASSETS = Map.of(
            "/", new Asset("/web/map.html", "text/html"),
            "/img/favicon.ico", new Asset("/web/favicon.ico", "image/x-icon"),
            "/img/drone-icon.png", new Asset("/web/img/drone-icon.png", "image/png"),
            "/img/target-icon.png", new Asset("/web/img/target-icon.png", "image/png"),
            "/img/home-icon.png", new Asset("/web/img/home-icon.png", "image/png"),
            "/css/style.css", new Asset("/web/css/style.css", "text/css"),
            "/js/script.js", new Asset("/web/js/script.js", "text/javascript")
    );

    private static boolean serveAsset(Asset asset, Response response, Callback callback) throws IOException {
        try (InputStream stream = MainHandler.class.getResourceAsStream(asset.resource())) {
            if (stream == null) {
                return notFound(response, callback);
            }

            ByteBuffer content = ByteBuffer.wrap(stream.readAllBytes());

            response.getHeaders().put(HttpHeader.CONTENT_TYPE, asset.contentType());
            response.getHeaders().put(HttpHeader.CONTENT_LENGTH, content.remaining());
            response.setStatus(HttpStatus.OK_200);
            response.write(true, content, callback);

            return true;
        }
    }

    private static boolean getTelemetry(Response response, Callback callback) {

        String data;

        try {
            data = FlightConfigService.getInstance().getJSONFlightStatus();
        } catch (JsonProcessingException e) {
            data = "JsonProcessingException: " + e.getMessage();
        }

        ByteBuffer content = ByteBuffer.wrap(data.getBytes(StandardCharsets.UTF_8));

        response.getHeaders().put(HttpHeader.CONTENT_TYPE, "application/json");
        response.getHeaders().put(HttpHeader.CONTENT_LENGTH, content.remaining());
        response.setStatus(HttpStatus.OK_200);
        response.write(true, content, callback);

        callback.succeeded();
        return true;
    }

    private static boolean updateMapPointList(Request request, Response response, Callback callback) {
        CompletableFuture<String> completable = Content.Source.asStringAsync(request, StandardCharsets.UTF_8);

        completable.whenComplete((requestContent, failure) ->
        {
            if (failure == null) {
                String data = new String(requestContent.getBytes(StandardCharsets.UTF_8));

                try {
                    MapPointList mapPoint = FlightConfigService.getInstance().getObjectMapper().readValue(data, MapPointList.class);

                    FlightConfigService.getInstance().getFlightConfig().getMapPoints().clear();
                    FlightConfigService.getInstance().getFlightConfig().getMapPoints().addAll(mapPoint.getPoints());
                } catch (JsonProcessingException ignored) {
                }

                ByteBuffer content = ByteBuffer.wrap("{\"status\": \"OK\"}".getBytes(StandardCharsets.UTF_8));
                response.getHeaders().put(HttpHeader.CONTENT_TYPE, "application/json");
                response.getHeaders().put(HttpHeader.CONTENT_LENGTH, content.remaining());
                response.setStatus(HttpStatus.OK_200);
                response.write(true, content, callback);

                callback.succeeded();
            } else {
                callback.failed(failure);
            }
        });

        return true;
    }

    private static boolean notFound(Response response, Callback callback) {
        response.setStatus(HttpStatus.NOT_FOUND_404);
        callback.succeeded();
        return false;
    }

    @Override
    public boolean handle(Request request, Response response, Callback callback) throws Exception {
        String path = request.getHttpURI().getPath();
        Asset asset = ASSETS.get(path);

        if (asset != null) {
            return serveAsset(asset, response, callback);
        }

        return switch (path) {
            case "/telemetry" -> getTelemetry(response, callback);
            case "/map-points" -> updateMapPointList(request, response, callback);
            default -> notFound(response, callback);
        };
    }

}
