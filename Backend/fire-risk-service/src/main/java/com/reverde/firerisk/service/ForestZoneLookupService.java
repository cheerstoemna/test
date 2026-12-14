package com.reverde.firerisk.service;

import com.reverde.firerisk.client.ForestClient;
import com.reverde.firerisk.client.ForestZoneDto;
import feign.FeignException;
import feign.RetryableException;
import feign.codec.DecodeException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ForestZoneLookupService {
    private final ForestClient forestClient;

    public ForestZoneLookupService(ForestClient forestClient) {
        this.forestClient = forestClient;
    }

    public ForestZoneDto requireZone(Long forestZoneId) {
        if (forestZoneId == null || forestZoneId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "forestZoneId must be positive");
        }

        ForestZoneDto zone;
        try {
            zone = forestClient.getZone(forestZoneId);
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (DecodeException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Invalid response from forest biodiversity service", exception);
        } catch (RetryableException exception) {
            throw unavailable(exception);
        } catch (FeignException exception) {
            if (exception.status() == 404) {
                throw notFound(exception);
            }
            if (exception.status() >= 500 || exception.status() < 0) {
                throw unavailable(exception);
            }
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Invalid response from forest biodiversity service", exception);
        } catch (RuntimeException exception) {
            throw unavailable(exception);
        }

        if (!isValid(zone, forestZoneId)) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Invalid response from forest biodiversity service");
        }
        return zone;
    }

    private boolean isValid(ForestZoneDto zone, Long requestedId) {
        if (zone == null || zone.id() == null || !requestedId.equals(zone.id())
                || zone.name() == null || zone.name().isBlank()
                || zone.governorate() == null || zone.governorate().isBlank()) {
            return false;
        }
        return validCoordinate(zone.latitude(), -90.0, 90.0)
                && validCoordinate(zone.longitude(), -180.0, 180.0);
    }

    private boolean validCoordinate(Double value, double min, double max) {
        return value == null || (Double.isFinite(value) && value >= min && value <= max);
    }

    private ResponseStatusException notFound(Exception cause) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Forest zone not found", cause);
    }

    private ResponseStatusException unavailable(Exception cause) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "Forest biodiversity service unavailable", cause);
    }
}