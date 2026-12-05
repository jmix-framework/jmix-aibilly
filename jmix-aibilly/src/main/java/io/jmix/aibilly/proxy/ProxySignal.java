package io.jmix.aibilly.proxy;

import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;

/**
 * One element of an upstream exchange as the proxy relays it: first the {@link Head} (status and
 * headers), then zero or more body {@link Chunk}s, in wire order.
 */
public sealed interface ProxySignal {

    /**
     * The upstream status line and headers.
     *
     * @param status  the HTTP status code
     * @param headers the response headers
     */
    record Head(int status, HttpHeaders headers) implements ProxySignal {
    }

    /**
     * A slice of the upstream body. Owns a pooled buffer: whoever consumes it must
     * {@link #release()} it.
     *
     * @param buffer the bytes
     */
    record Chunk(DataBuffer buffer) implements ProxySignal {

        /**
         * Copies the readable bytes out and releases the buffer.
         *
         * @return the bytes
         */
        public byte[] drain() {
            try {
                byte[] bytes = new byte[buffer.readableByteCount()];
                buffer.read(bytes);
                return bytes;
            } finally {
                release();
            }
        }

        /**
         * Returns the buffer to its pool.
         */
        public void release() {
            DataBufferUtils.release(buffer);
        }
    }
}
