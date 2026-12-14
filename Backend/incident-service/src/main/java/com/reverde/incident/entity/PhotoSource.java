package com.reverde.incident.entity;

/** How the photo reached the app. */
public enum PhotoSource {
    /** Captured live by the in-browser webcam: the browser builds the image, so it has no camera data (EXIF). */
    LIVE_CAMERA,
    /** A file: a phone camera picture or a file picked on the computer. Judged on everything, EXIF included. */
    FILE
}
