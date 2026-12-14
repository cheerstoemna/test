package com.reverde.fireriskfeignconfig;

import feign.codec.ErrorDecoder;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Per-client Feign configuration; this package is outside the application component scan. */
public class ForestClientConfiguration {
    @Bean
    public ErrorDecoder forestErrorDecoder() {
        return (methodKey, response) -> {
            if (response.status() == 404) {
                return new ResponseStatusException(HttpStatus.NOT_FOUND, "Forest zone not found");
            }
            if (response.status() >= 500) {
                return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                        "Forest biodiversity service unavailable");
            }
            return new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Invalid response from forest biodiversity service");
        };
    }
}