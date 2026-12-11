package com.tank.staffcore.recording;

public record RecordedEntry<T>(
    long timestampNanos,
    T data
) {
}