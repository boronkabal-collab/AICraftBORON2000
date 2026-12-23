package com.watermelon0117.aicraft.gpt;

import java.net.URI;
import java.net.http.HttpRequest;
import java.util.Objects;
import java.util.UUID;

/** Immutable server-side identity carried through asynchronous item generation. */
public record GenerationContext(UUID player, String station) {
    public GenerationContext {
        Objects.requireNonNull(player);
        if (!"alchemy".equals(station) && !"deconstructor".equals(station)) station = "items";
    }

    public static HttpRequest.Builder request(URI endpoint, GenerationContext context) {
        var request = HttpRequest.newBuilder(endpoint);
        if (context == null || endpoint.getPort() != 18085 || endpoint.getRawUserInfo() != null
                || !("127.0.0.1".equals(endpoint.getHost()) || "localhost".equalsIgnoreCase(endpoint.getHost()))) {
            return request;
        }
        // Research, names and icons are distinct operations. A network retry reuses the built request.
        return request.header("X-AICraft-Player", context.player().toString())
                .header("X-AICraft-Operation", UUID.randomUUID().toString())
                .header("X-AICraft-Station", context.station());
    }
}
