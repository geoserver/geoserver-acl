/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.autoconfigure.webapi.compression;

import static org.springframework.http.HttpHeaders.ACCEPT_ENCODING;
import static org.springframework.http.HttpHeaders.CONTENT_ENCODING;
import static org.springframework.http.HttpHeaders.CONTENT_LENGTH;
import static org.springframework.http.HttpHeaders.VARY;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.util.zip.GZIPOutputStream;

/**
 * Sends the body of a response in one of three ways, chosen at its first byte and as it grows.
 *
 * <p>A body that will not be compressed goes straight to the client: its content type is not listed, the status
 * is not 200, or the response already has a {@code Content-Encoding}. A body to compress stays in memory and is
 * compressed at once by {@link #finish()}, with a {@code Content-Length}, or sent as it is when it stays below the
 * minimum size. A body larger than the buffer limit is compressed as it is written, with the JDK's gzip at the
 * same level, to keep the memory of a request bounded.
 */
class GzipResponseWrapper extends HttpServletResponseWrapper {

    private enum Mode {
        /** Nothing written yet. */
        UNDECIDED,
        /** Held in memory, compressed by {@link #finish()}. */
        BUFFERED,
        /** Written to the client as it is. */
        DIRECT,
        /** Compressed as it is written. */
        STREAMED
    }

    private static final String GZIP = "gzip";

    private final GzipSettings settings;

    private Mode mode = Mode.UNDECIDED;

    private BodyBuffer buffer;

    private GZIPOutputStream gzipStream;

    private Long contentLength;

    private ServletOutputStream outputStream;

    private PrintWriter writer;

    GzipResponseWrapper(HttpServletResponse response, GzipSettings settings) {
        super(response);
        this.settings = settings;
    }

    /** Sends what the body still holds, once the request is complete. */
    void finish() throws IOException {
        if (writer != null) {
            writer.flush();
        }
        if (mode == Mode.BUFFERED) {
            sendBuffered();
        } else if (mode == Mode.STREAMED) {
            gzipStream.finish();
        } else if (mode == Mode.UNDECIDED) {
            applyContentLength();
        }
    }

    @Override
    public ServletOutputStream getOutputStream() {
        if (writer != null) {
            throw new IllegalStateException("getWriter() has already been called");
        }
        return bodyStream();
    }

    @Override
    public PrintWriter getWriter() throws IOException {
        if (writer == null) {
            if (outputStream != null) {
                throw new IllegalStateException("getOutputStream() has already been called");
            }
            writer = new PrintWriter(new OutputStreamWriter(bodyStream(), getCharacterEncoding()));
        }
        return writer;
    }

    @Override
    public void flushBuffer() throws IOException {
        if (writer != null) {
            writer.flush();
        }
        if (mode == Mode.DIRECT) {
            super.flushBuffer();
        }
    }

    @Override
    public void resetBuffer() {
        super.resetBuffer();
        discardBody();
    }

    @Override
    public void reset() {
        super.reset();
        discardBody();
        contentLength = null;
    }

    @Override
    public void sendError(int status) throws IOException {
        discardBody();
        mode = Mode.DIRECT;
        super.sendError(status);
    }

    @Override
    public void sendError(int status, String message) throws IOException {
        discardBody();
        mode = Mode.DIRECT;
        super.sendError(status, message);
    }

    @Override
    public void setContentLength(int length) {
        setContentLengthLong(length);
    }

    @Override
    public void setContentLengthLong(long length) {
        if (mode == Mode.DIRECT) {
            super.setContentLengthLong(length);
        } else {
            contentLength = length;
        }
    }

    @Override
    public void setHeader(String name, String value) {
        if (CONTENT_LENGTH.equalsIgnoreCase(name)) {
            setContentLengthLong(Long.parseLong(value));
        } else {
            super.setHeader(name, value);
        }
    }

    @Override
    public void addHeader(String name, String value) {
        if (CONTENT_LENGTH.equalsIgnoreCase(name)) {
            setContentLengthLong(Long.parseLong(value));
        } else {
            super.addHeader(name, value);
        }
    }

    @Override
    public void setIntHeader(String name, int value) {
        if (CONTENT_LENGTH.equalsIgnoreCase(name)) {
            setContentLengthLong(value);
        } else {
            super.setIntHeader(name, value);
        }
    }

    @Override
    public void addIntHeader(String name, int value) {
        if (CONTENT_LENGTH.equalsIgnoreCase(name)) {
            setContentLengthLong(value);
        } else {
            super.addIntHeader(name, value);
        }
    }

    private void write(byte[] bytes, int offset, int length) throws IOException {
        if (mode == Mode.UNDECIDED) {
            mode = chooseMode();
        }
        if (mode == Mode.BUFFERED) {
            hold(bytes, offset, length);
        } else if (mode == Mode.STREAMED) {
            gzipStream.write(bytes, offset, length);
        } else {
            getResponse().getOutputStream().write(bytes, offset, length);
        }
    }

    private Mode chooseMode() {
        boolean notEncoded = getHeader(CONTENT_ENCODING) == null;
        boolean compressible = settings.isCompressible(getStatus()) && settings.isCompressible(getContentType());
        if (notEncoded && compressible) {
            buffer = new BodyBuffer();
            return Mode.BUFFERED;
        }
        applyContentLength();
        return Mode.DIRECT;
    }

    private void hold(byte[] bytes, int offset, int length) throws IOException {
        buffer.write(bytes, offset, length);
        if (buffer.size() > settings.bufferLimit()) {
            startStreaming();
        }
    }

    private void startStreaming() throws IOException {
        mode = Mode.STREAMED;
        contentLength = null;
        addGzipHeaders();
        gzipStream = new LeveledGzipOutputStream(getResponse().getOutputStream(), GzipCompressor.LEVEL);
        gzipStream.write(buffer.array(), 0, buffer.size());
        buffer = null;
    }

    private void sendBuffered() throws IOException {
        HttpServletResponse response = (HttpServletResponse) getResponse();
        int size = buffer.size();
        boolean compress = size >= settings.minResponseSize() && settings.isCompressible(getStatus());
        if (compress) {
            byte[] gzipped = settings.compressor().gzip(buffer.array(), size);
            addGzipHeaders();
            response.setContentLength(gzipped.length);
            response.getOutputStream().write(gzipped);
        } else {
            response.setContentLength(size);
            response.getOutputStream().write(buffer.array(), 0, size);
        }
        buffer = null;
    }

    private void addGzipHeaders() {
        HttpServletResponse response = (HttpServletResponse) getResponse();
        response.setHeader(CONTENT_ENCODING, GZIP);
        response.addHeader(VARY, ACCEPT_ENCODING);
    }

    private void applyContentLength() {
        if (contentLength != null) {
            getResponse().setContentLengthLong(contentLength);
        }
    }

    private void discardBody() {
        if (buffer != null) {
            buffer.reset();
        }
    }

    private ServletOutputStream bodyStream() {
        if (outputStream == null) {
            outputStream = new BodyStream();
        }
        return outputStream;
    }

    /** Writes into the body through {@link GzipResponseWrapper#write(byte[], int, int)}. */
    private class BodyStream extends ServletOutputStream {

        @Override
        public void write(int b) throws IOException {
            GzipResponseWrapper.this.write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            GzipResponseWrapper.this.write(bytes, offset, length);
        }

        @Override
        public void flush() throws IOException {
            if (mode == Mode.DIRECT) {
                getResponse().getOutputStream().flush();
            }
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setWriteListener(WriteListener listener) {
            throw new UnsupportedOperationException("non-blocking writes are not supported");
        }
    }

    /** Gives access to the array of the buffer, to compress it without a copy. */
    private static class BodyBuffer extends ByteArrayOutputStream {

        BodyBuffer() {
            super(8192);
        }

        byte[] array() {
            return buf;
        }
    }
}
