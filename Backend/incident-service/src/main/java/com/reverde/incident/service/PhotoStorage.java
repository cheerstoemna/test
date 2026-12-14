package com.reverde.incident.service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Keeps photo files on disk, outside the database, under random names chosen by the server. */
@Component
public class PhotoStorage {
    private final Path directory;

    public PhotoStorage(@Value("${reverde.incident.photos.dir:${user.home}/.reverde/incident-photos}") String directory) {
        this.directory = Path.of(directory).toAbsolutePath().normalize();
    }

    /** The format detected from the file's first bytes; the client's declared type is not trusted. */
    public enum ImageType {
        JPEG("image/jpeg", "jpg"), PNG("image/png", "png"), WEBP("image/webp", "webp");

        public final String contentType;
        public final String extension;

        ImageType(String contentType, String extension) {
            this.contentType = contentType;
            this.extension = extension;
        }
    }

    public static ImageType detect(byte[] bytes) {
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8 && (bytes[2] & 0xFF) == 0xFF) {
            return ImageType.JPEG;
        }
        if (bytes.length >= 8 && (bytes[0] & 0xFF) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G'
                && bytes[4] == 0x0D && bytes[5] == 0x0A && bytes[6] == 0x1A && bytes[7] == 0x0A) {
            return ImageType.PNG;
        }
        if (bytes.length >= 12 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') {
            return ImageType.WEBP;
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Only JPEG, PNG or WEBP photos are accepted.");
    }

    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public String store(byte[] bytes, ImageType type) {
        String name = UUID.randomUUID() + "." + type.extension;
        try {
            Files.createDirectories(directory);
            Files.write(resolve(name), bytes, StandardOpenOption.CREATE_NEW);
            return name;
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "The photo could not be saved.", exception);
        }
    }

    public byte[] read(String name) {
        try {
            return Files.readAllBytes(resolve(name));
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "The photo file is missing on the server.", exception);
        }
    }

    public void deleteQuietly(String name) {
        try {
            Files.deleteIfExists(resolve(name));
        } catch (IOException | UncheckedIOException ignored) {
            // Best effort cleanup of a file whose database row could not be saved.
        }
    }

    private Path resolve(String name) {
        Path path = directory.resolve(name).normalize();
        if (!path.getParent().equals(directory)) {
            throw new IllegalArgumentException("Invalid stored photo name");
        }
        return path;
    }
}
