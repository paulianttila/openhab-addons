/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.openhab.binding.swegoncasa.internal.connection;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.swegoncasa.internal.protocol.FrameExtractor;
import org.openhab.core.util.HexUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * UDP transport connector for RS-485-to-Ethernet converters (e.g. USR-TCP232-24).
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class UdpConnector implements SwegonConnector {

    private static final int SOCKET_TIMEOUT_MS = 1000;
    private static final int RECEIVE_BUFFER_SIZE = 1024;

    private final Logger logger = LoggerFactory.getLogger(UdpConnector.class);
    private final int listenPort;
    private final String sendHost;
    private final int sendPort;
    private final String threadName;

    private volatile boolean running;
    private volatile @Nullable DatagramSocket socket;
    private volatile @Nullable InetSocketAddress lastRemoteAddress;
    private @Nullable Thread receiverThread;

    public UdpConnector(int listenPort, String sendHost, int sendPort, String threadName) {
        this.listenPort = listenPort;
        this.sendHost = sendHost.trim();
        this.sendPort = sendPort;
        this.threadName = threadName;
    }

    @Override
    public synchronized void connect(SwegonFrameListener listener) throws IOException {
        if (running) {
            return;
        }
        DatagramSocket sock = new DatagramSocket(listenPort);
        sock.setSoTimeout(SOCKET_TIMEOUT_MS);
        this.socket = sock;
        this.running = true;

        Thread thread = new Thread(() -> receiveLoop(sock, listener), threadName);
        thread.setDaemon(true);
        thread.start();
        this.receiverThread = thread;
        logger.debug("UDP connector listening on port {}", sock.getLocalPort());
    }

    @Override
    public synchronized void disconnect() {
        logger.debug("Disconnecting UDP connector (port {})", listenPort);
        running = false;
        DatagramSocket sock = this.socket;
        this.socket = null;
        if (sock != null && !sock.isClosed()) {
            sock.close();
        }
        Thread thread = this.receiverThread;
        this.receiverThread = null;
        if (thread != null && !thread.equals(Thread.currentThread())) {
            thread.interrupt();
            try {
                thread.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean send(byte[] frame) {
        DatagramSocket sock = this.socket;
        if (sock == null || sock.isClosed()) {
            return false;
        }

        InetSocketAddress lastRemote = this.lastRemoteAddress;
        try {
            InetAddress targetAddress;
            if (!sendHost.isEmpty()) {
                targetAddress = InetAddress.getByName(sendHost);
            } else if (lastRemote != null) {
                targetAddress = lastRemote.getAddress();
            } else {
                logger.warn("Cannot send UDP frame: no target host known yet");
                return false;
            }

            int targetPort = sendPort > 0 ? sendPort : (lastRemote != null ? lastRemote.getPort() : 0);
            if (targetPort <= 0) {
                logger.warn("Cannot send UDP frame: no target port known yet");
                return false;
            }

            DatagramPacket packet = new DatagramPacket(frame, frame.length, targetAddress, targetPort);
            sock.send(packet);
            if (logger.isDebugEnabled()) {
                logger.debug("Sent UDP frame ({} bytes) to {}:{}: {}", frame.length, targetAddress.getHostAddress(),
                        targetPort, HexUtils.bytesToHex(frame));
            }
            return true;
        } catch (IOException e) {
            logger.debug("Failed to send UDP frame: {}", e.getMessage());
            return false;
        }
    }

    @Override
    public boolean isConnected() {
        DatagramSocket sock = this.socket;
        return running && sock != null && !sock.isClosed();
    }

    public int getLocalPort() {
        DatagramSocket sock = this.socket;
        return sock != null ? sock.getLocalPort() : -1;
    }

    private void receiveLoop(DatagramSocket sock, SwegonFrameListener listener) {
        FrameExtractor extractor = new FrameExtractor();
        byte[] buf = new byte[RECEIVE_BUFFER_SIZE];

        while (running && !sock.isClosed()) {
            DatagramPacket packet = new DatagramPacket(buf, buf.length);
            try {
                sock.receive(packet);
                InetSocketAddress remote = new InetSocketAddress(packet.getAddress(), packet.getPort());
                if (!remote.equals(lastRemoteAddress)) {
                    logger.debug("Learned remote UDP peer {}:{}", remote.getAddress().getHostAddress(),
                            remote.getPort());
                    lastRemoteAddress = remote;
                }
                int len = packet.getLength();
                if (len > 0) {
                    if (logger.isTraceEnabled()) {
                        logger.trace("Received {} bytes from {}:{}", len, packet.getAddress().getHostAddress(),
                                packet.getPort());
                    }
                    extractor.feed(packet.getData(), len, listener::onFrameReceived);
                }
            } catch (SocketTimeoutException e) {
                // Normal poll timeout to check running flag
            } catch (IOException e) {
                if (running) {
                    logger.debug("UDP receive error: {}", e.getMessage());
                    listener.onConnectionError("UDP receive error: " + e.getMessage());
                }
                break;
            }
        }
        logger.debug("UDP receiver loop stopped");
    }
}
