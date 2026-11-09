package dev.e2e.desktop.process;

/**
 * A single stream's captured output with a hard byte cap. Keeps draining
 * after the cap is hit (discarding further bytes) so a chatty child never
 * blocks on a full pipe; {@link #overflowed()} records that the bound was
 * exceeded so the caller can reject the result instead of trusting a
 * truncated stream.
 */
final class BoundedBuffer {

    private final int capacity;
    private final byte[] data;
    private int size;
    private long total;
    private boolean overflowed;

    BoundedBuffer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.data = new byte[capacity];
    }

    synchronized void write(byte[] chunk, int offset, int length) {
        total += length;
        int remaining = capacity - size;
        if (length > remaining) {
            overflowed = true;
            if (remaining > 0) {
                System.arraycopy(chunk, offset, data, size, remaining);
                size = capacity;
            }
        } else {
            System.arraycopy(chunk, offset, data, size, length);
            size += length;
        }
    }

    synchronized boolean overflowed() {
        return overflowed;
    }

    synchronized long totalBytes() {
        return total;
    }

    synchronized String utf8() {
        return new String(data, 0, size, java.nio.charset.StandardCharsets.UTF_8);
    }
}
