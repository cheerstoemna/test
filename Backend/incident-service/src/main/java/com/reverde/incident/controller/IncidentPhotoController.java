package com.reverde.incident.controller;

import com.reverde.incident.dto.IncidentPhotoResponse;
import com.reverde.incident.dto.SameFireResponse;
import com.reverde.incident.entity.IncidentPhoto;
import com.reverde.incident.service.IncidentPhotoService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/fire-incidents/{incidentId}")
@Tag(name = "Incident photos", description = "Photo evidence checked by analytics-service, duplicate photos, "
        + "and reports of the same fire. Suggestions only: the officer verifies.")
public class IncidentPhotoController {
    private final IncidentPhotoService photos;
    private final com.reverde.incident.service.FireIncidentService incidents;
    private final com.reverde.incident.security.IncidentAccess access;

    public IncidentPhotoController(IncidentPhotoService photos, com.reverde.incident.service.FireIncidentService incidents,
                                   com.reverde.incident.security.IncidentAccess access) {
        this.photos = photos;
        this.incidents = incidents;
        this.access = access;
    }

    /** Officers see every incident's photos; a reporter only those of their own reports. */
    private void requireView(Long incidentId) {
        access.requireView(incidents.getIncidentById(incidentId));
    }

    @PostMapping(value = "/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Upload a photo of the fire",
            description = "Field `image`: JPEG, PNG or WEBP, max 10 MB, at most 10 per incident. The photo is saved "
                    + "first, then sent to analytics-service. If Analytics is down or its model is not trained, the "
                    + "photo is still saved with analysis PENDING (retry with POST .../analysis). "
                    + "Errors: 400 not an image, 404 unknown incident, 409 CLOSED incident or photo limit, 413 too large.")
    public IncidentPhotoResponse upload(
            @PathVariable Long incidentId,
            @RequestPart("image") MultipartFile image,
            @Parameter(description = "When the photo was taken, ISO-8601, e.g. 2026-12-13T14:20:00Z")
            @RequestParam(required = false) Instant capturedAt,
            @RequestParam(required = false) Double captureLatitude,
            @RequestParam(required = false) Double captureLongitude,
            @RequestParam(required = false) com.reverde.incident.entity.PhotoSource source) {
        requireView(incidentId);
        return photos.upload(incidentId, image, capturedAt, captureLatitude, captureLongitude, source);
    }

    @GetMapping("/photos")
    @Operation(summary = "List an incident's photos with their analysis and possible duplicates")
    public List<IncidentPhotoResponse> list(@PathVariable Long incidentId) {
        requireView(incidentId);
        return photos.list(incidentId);
    }

    @GetMapping("/photos/{photoId}")
    @Operation(summary = "Read one photo's details, analysis and possible duplicates")
    public IncidentPhotoResponse get(@PathVariable Long incidentId, @PathVariable Long photoId) {
        requireView(incidentId);
        return photos.get(incidentId, photoId);
    }

    @GetMapping("/photos/{photoId}/file")
    @Operation(summary = "Download the photo itself (to display it)")
    public ResponseEntity<byte[]> file(@PathVariable Long incidentId, @PathVariable Long photoId) {
        requireView(incidentId);
        IncidentPhoto photo = photos.file(incidentId, photoId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(photo.getContentType()))
                .cacheControl(CacheControl.noCache())
                .header("X-Content-Type-Options", "nosniff")
                .body(photos.bytes(photo));
    }

    @PostMapping("/photos/{photoId}/analysis")
    @Operation(summary = "Analyse the photo again",
            description = "For a PENDING photo after Analytics is back, or after a new model was trained.")
    public IncidentPhotoResponse reanalyze(@PathVariable Long incidentId, @PathVariable Long photoId) {
        access.requireReviewer("analyse a photo again");
        return photos.reanalyze(incidentId, photoId);
    }

    @GetMapping("/same-fire")
    @Operation(summary = "Find other reports of probably the same fire",
            description = "Compares incidents from the day before to the day after, using analytics-service. "
                    + "Close in place (maxDistanceKm, default 2) and time links reports. 503 if Analytics is down.")
    public SameFireResponse sameFire(@PathVariable Long incidentId,
                                     @RequestParam(defaultValue = "2") double maxDistanceKm) {
        access.requireReviewer("compare reports of the same fire");
        return photos.sameFire(incidentId, maxDistanceKm);
    }
}
