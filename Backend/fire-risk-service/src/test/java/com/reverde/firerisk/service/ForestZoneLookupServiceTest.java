package com.reverde.firerisk.service;

import com.reverde.firerisk.client.ForestClient;
import com.reverde.firerisk.client.ForestZoneDto;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ForestZoneLookupServiceTest {
    @Mock
    ForestClient forestClient;

    @InjectMocks
    ForestZoneLookupService service;

    @Test
    void returnsValidZoneFromBiodiversity() {
        ForestZoneDto zone = new ForestZoneDto(4L, "North Ridge", "Jendouba", 36.8, 8.7);
        when(forestClient.getZone(4L)).thenReturn(zone);

        assertSame(zone, service.requireZone(4L));
    }

    @Test
    void mapsBiodiversity404ToForestZoneNotFound() {
        when(forestClient.getZone(404L)).thenThrow(
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Forest zone not found"));

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> service.requireZone(404L));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatusCode());
        assertEquals("Forest zone not found", exception.getReason());
    }

    @Test
    void mapsBiodiversity503ToServiceUnavailable() {
        when(forestClient.getZone(5L)).thenThrow(
                new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                        "Forest biodiversity service unavailable"));

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> service.requireZone(5L));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, exception.getStatusCode());
        assertEquals("Forest biodiversity service unavailable", exception.getReason());
    }
}