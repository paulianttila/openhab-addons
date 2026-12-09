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

import static org.junit.jupiter.api.Assertions.*;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.swegoncasa.internal.protocol.SwegonFrame;
import org.openhab.binding.swegoncasa.internal.protocol.SwegonFrames;
import org.openhab.binding.swegoncasa.internal.protocol.SwegonProtocol;
import org.openhab.core.util.HexUtils;

/**
 * Loopback tests for {@link UdpConnector}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class UdpConnectorTest {

    @Test
    void receivesFramesAndRepliesToAutoLearnedRemoteAddress() throws Exception {
        UdpConnector connector = new UdpConnector(0, "", 0, "test-swegon-udp");
        CountDownLatch receivedLatch = new CountDownLatch(1);
        AtomicReference<SwegonFrame> receivedFrame = new AtomicReference<>();

        connector.connect(new SwegonFrameListener() {
            @Override
            public void onFrameReceived(SwegonFrame frame) {
                receivedFrame.set(frame);
                receivedLatch.countDown();
            }

            @Override
            public void onConnectionError(String reason) {
                fail("Unexpected connection error: " + reason);
            }
        });

        try (DatagramSocket peer = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
            peer.setSoTimeout(2000);
            byte[] pkt = HexUtils.hexToBytes("CC6485FD0A046F01A001B442");
            peer.send(new DatagramPacket(pkt, pkt.length, InetAddress.getLoopbackAddress(), connector.getLocalPort()));

            assertTrue(receivedLatch.await(2, TimeUnit.SECONDS), "Timed out waiting for UDP frame");
            SwegonFrame frame = receivedFrame.get();
            assertNotNull(frame);
            assertEquals(SwegonProtocol.MSG_WEEKLY_CLOCK, frame.getMsgType());

            // Send back via auto-learned remote address
            byte[] reply = SwegonFrames.buildClaimAddress(0x02);
            assertTrue(connector.send(reply));

            byte[] buf = new byte[64];
            DatagramPacket replyPkt = new DatagramPacket(buf, buf.length);
            peer.receive(replyPkt);
            byte[] actual = new byte[replyPkt.getLength()];
            System.arraycopy(replyPkt.getData(), 0, actual, 0, actual.length);
            assertArrayEquals(reply, actual);
        } finally {
            connector.disconnect();
            assertFalse(connector.isConnected());
        }
    }
}
