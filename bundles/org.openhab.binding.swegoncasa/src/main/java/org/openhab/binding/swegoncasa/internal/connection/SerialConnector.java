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
import java.io.InputStream;
import java.io.OutputStream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.swegoncasa.internal.protocol.FrameExtractor;
import org.openhab.core.io.transport.serial.PortInUseException;
import org.openhab.core.io.transport.serial.SerialPort;
import org.openhab.core.io.transport.serial.SerialPortIdentifier;
import org.openhab.core.io.transport.serial.SerialPortManager;
import org.openhab.core.io.transport.serial.UnsupportedCommOperationException;
import org.openhab.core.util.HexUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Direct RS-485 serial port connector (38400 baud, 8N1) using openHAB's {@link SerialPortManager}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class SerialConnector implements SwegonConnector {

    private static final int BAUD_RATE = 38400;
    private static final int OPEN_TIMEOUT_MS = 2000;
    private static final int RECEIVE_TIMEOUT_MS = 1000;
    private static final int READ_BUFFER_SIZE = 256;

    private final Logger logger = LoggerFactory.getLogger(SerialConnector.class);
    private final SerialPortManager serialPortManager;
    private final String portName;
    private final String threadName;
    private final Object writeLock = new Object();

    private volatile boolean running;
    private volatile @Nullable SerialPort serialPort;
    private volatile @Nullable InputStream inputStream;
    private volatile @Nullable OutputStream outputStream;
    private @Nullable Thread readerThread;

    public SerialConnector(SerialPortManager serialPortManager, String portName, String threadName) {
        this.serialPortManager = serialPortManager;
        this.portName = portName;
        this.threadName = threadName;
    }

    @Override
    public synchronized void connect(SwegonFrameListener listener) throws IOException {
        if (running) {
            return;
        }
        SerialPortIdentifier portIdentifier = serialPortManager.getIdentifier(portName);
        if (portIdentifier == null) {
            throw new IOException("Serial port not found: " + portName);
        }

        SerialPort port;
        try {
            port = portIdentifier.open(SerialConnector.class.getName(), OPEN_TIMEOUT_MS);
            port.setSerialPortParams(BAUD_RATE, SerialPort.DATABITS_8, SerialPort.STOPBITS_1, SerialPort.PARITY_NONE);
            port.enableReceiveTimeout(RECEIVE_TIMEOUT_MS);
            port.enableReceiveThreshold(1);
        } catch (PortInUseException | UnsupportedCommOperationException e) {
            throw new IOException("Failed to open serial port " + portName + ": " + e.getMessage(), e);
        }

        InputStream in = port.getInputStream();
        OutputStream out = port.getOutputStream();
        if (in == null || out == null) {
            port.close();
            throw new IOException("Serial port " + portName + " did not provide I/O streams");
        }

        this.serialPort = port;
        this.inputStream = in;
        this.outputStream = out;
        this.running = true;

        Thread thread = new Thread(() -> readLoop(in, listener), threadName);
        thread.setDaemon(true);
        thread.start();
        this.readerThread = thread;
        logger.debug("Serial connector opened {} ({} 8N1)", portName, BAUD_RATE);
    }

    @Override
    public synchronized void disconnect() {
        logger.debug("Disconnecting serial connector ({})", portName);
        running = false;
        InputStream in = this.inputStream;
        OutputStream out = this.outputStream;
        SerialPort port = this.serialPort;
        this.inputStream = null;
        this.outputStream = null;
        this.serialPort = null;

        if (in != null) {
            try {
                in.close();
            } catch (IOException ignored) {
            }
        }
        if (out != null) {
            try {
                out.close();
            } catch (IOException ignored) {
            }
        }
        if (port != null) {
            port.close();
        }
        Thread thread = this.readerThread;
        this.readerThread = null;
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
        OutputStream out = this.outputStream;
        if (out == null || !running) {
            return false;
        }
        synchronized (writeLock) {
            try {
                out.write(frame);
                out.flush();
                if (logger.isDebugEnabled()) {
                    logger.debug("Sent serial frame ({} bytes) on {}: {}", frame.length, portName,
                            HexUtils.bytesToHex(frame));
                }
                return true;
            } catch (IOException e) {
                logger.debug("Failed to write serial frame on {}: {}", portName, e.getMessage());
                return false;
            }
        }
    }

    @Override
    public boolean isConnected() {
        return running && serialPort != null;
    }

    private void readLoop(InputStream in, SwegonFrameListener listener) {
        FrameExtractor extractor = new FrameExtractor();
        byte[] buf = new byte[READ_BUFFER_SIZE];

        while (running) {
            try {
                int len = in.read(buf);
                if (len > 0) {
                    extractor.feed(buf, len, listener::onFrameReceived);
                } else if (len < 0) {
                    if (running) {
                        listener.onConnectionError("Serial port stream closed: " + portName);
                    }
                    break;
                }
            } catch (IOException e) {
                if (running) {
                    logger.debug("Serial read error on {}: {}", portName, e.getMessage());
                    listener.onConnectionError("Serial read error: " + e.getMessage());
                }
                break;
            }
        }
        logger.debug("Serial reader loop stopped for {}", portName);
    }
}
