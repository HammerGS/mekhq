/*
 * Copyright (C) 2026 The MegaMek Team. All Rights Reserved.
 *
 * This file is part of MekHQ.
 *
 * MekHQ is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License (GPL),
 * version 3 or (at your option) any later version,
 * as published by the Free Software Foundation.
 *
 * MekHQ is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty
 * of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * A copy of the GPL should have been included with this project;
 * if not, see <https://www.gnu.org/licenses/>.
 *
 * NOTICE: The MegaMek organization is a non-profit group of volunteers
 * creating free software for the BattleTech community.
 *
 * MechWarrior, BattleMech, `Mech and AeroTech are registered trademarks
 * of The Topps Company, Inc. All Rights Reserved.
 *
 * Catalyst Game Labs and the Catalyst Game Labs logo are trademarks of
 * InMediaRes Productions, LLC.
 *
 * MechWarrior Copyright Microsoft Corporation. MekHQ was created under
 * Microsoft's "Game Content Usage Rules"
 * <https://www.xbox.com/en-US/developers/rules> and it is not endorsed by or
 * affiliated with Microsoft.
 */
package mekhq.session;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

import megamek.logging.MMLogger;

/**
 * One open connection in a campaign session, used by the host and by a player alike.
 *
 * <p>A reader thread hands each message that arrives to the {@link Handler}. A writer thread sends queued messages,
 * so a slow connection never holds up whoever is sending.</p>
 */
final class SessionConnection {
    private static final MMLogger LOGGER = MMLogger.create(SessionConnection.class);
    private static final byte[] NO_PAYLOAD = new byte[0];

    /** Receives what happens on a connection. Both methods are called from the connection's own threads. */
    interface Handler {
        /**
         * A message arrived.
         *
         * @param connection the connection it arrived on
         * @param frame      the message and its payload
         */
        void onMessage(SessionConnection connection, SessionFrame frame);

        /**
         * The connection closed. Called once.
         *
         * @param connection the connection that closed
         * @param reason     why, for the log and the user
         */
        void onClosed(SessionConnection connection, String reason);
    }

    /**
     * A message waiting to be sent.
     *
     * @param message     the message, or {@code null} to close the connection once everything before it is sent
     * @param payload     the bytes sent with it
     * @param closeReason the reason to close with when {@code message} is {@code null}
     */
    private record Outgoing(SessionMessage message, byte[] payload, String closeReason) {}

    /**
     * Notes the time whenever any bytes arrive. A large campaign copy can take minutes on a slow link, and it must not
     * look like silence while it is still coming in.
     */
    private final class HeardInputStream extends FilterInputStream {
        private HeardInputStream(InputStream source) {
            super(source);
        }

        @Override
        public int read() throws IOException {
            int value = super.read();
            if (value >= 0) {
                lastHeardMillis = System.currentTimeMillis();
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int count = super.read(buffer, offset, length);
            if (count > 0) {
                lastHeardMillis = System.currentTimeMillis();
            }
            return count;
        }
    }

    private final Socket socket;
    private final String label;
    private final Handler handler;
    private final boolean acceptsPayload;
    private final BlockingQueue<Outgoing> sendQueue = new LinkedBlockingQueue<>();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private volatile long lastHeardMillis = System.currentTimeMillis();

    /**
     * @param socket         the open socket
     * @param label          a short name for log lines and thread names
     * @param handler        receives messages and the close
     * @param acceptsPayload {@code true} if the other side may send campaign copies. Only the host sends them, so the
     *                       host passes {@code false} and drops anyone who tries
     */
    SessionConnection(Socket socket, String label, Handler handler, boolean acceptsPayload) {
        this.socket = socket;
        this.label = label;
        this.handler = handler;
        this.acceptsPayload = acceptsPayload;
    }

    /** Starts the reader and writer threads. */
    void start() {
        Thread reader = new Thread(this::readLoop, "CampaignSession reader " + label);
        reader.setDaemon(true);
        reader.start();
        Thread writer = new Thread(this::writeLoop, "CampaignSession writer " + label);
        writer.setDaemon(true);
        writer.start();
    }

    /**
     * Queues a message with no payload.
     *
     * @param message the message to send
     */
    void send(SessionMessage message) {
        send(message, NO_PAYLOAD);
    }

    /**
     * Queues a message. If too many are already waiting, the other side is too slow and the connection is dropped.
     *
     * @param message the message to send
     * @param payload the bytes to send with it
     */
    void send(SessionMessage message, byte[] payload) {
        if (closed.get()) {
            return;
        }
        if (sendQueue.size() >= SessionLimits.MAX_QUEUED_MESSAGES) {
            LOGGER.warn("[CampaignSession] {}: {} messages waiting to send, dropping the connection", label,
                  sendQueue.size());
            close("too slow");
            return;
        }
        sendQueue.add(new Outgoing(message, payload, ""));
    }

    /**
     * Sends one last message, then closes the connection.
     *
     * @param lastMessage the message to send before closing
     * @param reason      why the connection is closing
     */
    void sendThenClose(SessionMessage lastMessage, String reason) {
        if (closed.get()) {
            return;
        }
        sendQueue.add(new Outgoing(lastMessage, NO_PAYLOAD, ""));
        sendQueue.add(new Outgoing(null, NO_PAYLOAD, reason));
    }

    /**
     * Closes the connection now. Safe to call more than once and from any thread.
     *
     * @param reason why, passed to the handler
     */
    void close(String reason) {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        try {
            socket.close();
        } catch (IOException exception) {
            LOGGER.debug("[CampaignSession] {}: error closing the socket: {}", label, exception.getMessage());
        }
        // Wake the writer so it can end
        sendQueue.add(new Outgoing(null, NO_PAYLOAD, reason));
        handler.onClosed(this, reason);
    }

    /**
     * @return {@code true} once the connection has closed
     */
    boolean isClosed() {
        return closed.get();
    }

    /**
     * @return how long ago anything last arrived, part of a message included, in milliseconds
     */
    long millisSinceLastHeard() {
        return System.currentTimeMillis() - lastHeardMillis;
    }

    /**
     * @return the other side's address, for the log and the GM's player list
     */
    String getRemoteAddress() {
        return String.valueOf(socket.getRemoteSocketAddress());
    }

    private void readLoop() {
        try {
            InputStream input = new BufferedInputStream(new HeardInputStream(socket.getInputStream()));
            while (!closed.get()) {
                SessionFrame frame = SessionCodec.read(input, acceptsPayload);
                handler.onMessage(this, frame);
            }
        } catch (EOFException exception) {
            close("the other side closed the connection");
        } catch (SessionProtocolException exception) {
            LOGGER.warn("[CampaignSession] {}: bad message, dropping the connection: {}", label,
                  exception.getMessage());
            close("bad message");
        } catch (IOException exception) {
            if (!closed.get()) {
                LOGGER.info("[CampaignSession] {}: connection lost: {}", label, exception.getMessage());
            }
            close("connection lost");
        } catch (RuntimeException exception) {
            LOGGER.error("[CampaignSession] {}: error handling a message", label, exception);
            close("internal error");
        }
    }

    private void writeLoop() {
        try {
            OutputStream output = new BufferedOutputStream(socket.getOutputStream());
            while (!closed.get()) {
                Outgoing outgoing = sendQueue.take();
                if (outgoing.message() == null) {
                    close(outgoing.closeReason());
                    return;
                }
                SessionCodec.write(output, outgoing.message(), outgoing.payload());
            }
        } catch (IOException exception) {
            if (!closed.get()) {
                LOGGER.info("[CampaignSession] {}: could not send: {}", label, exception.getMessage());
            }
            close("connection lost");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            close("interrupted");
        }
    }
}
