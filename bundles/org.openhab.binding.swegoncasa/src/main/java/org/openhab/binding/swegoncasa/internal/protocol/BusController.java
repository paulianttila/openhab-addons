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
package org.openhab.binding.swegoncasa.internal.protocol;

import static org.openhab.binding.swegoncasa.internal.protocol.SwegonProtocol.*;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Swegon Casa RS-485 bus arbitration controller.
 * <p>
 * Handles dynamic slave address claiming ({@code 0xAA}), token grant/release ({@code 0xA0}),
 * queued write command transmission with retries, optional active {@code 0x10}/{@code 0x11} polling
 * (automatically paused when an external poller such as a Modbus gateway is detected), ACK matching,
 * and 5-second token timeout recovery.
 * Must be invoked inline on the receiver thread so responses meet the RS-485 time-slot window.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class BusController {

    public static final long DEFAULT_TOKEN_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(5);
    public static final long DEFAULT_POLL_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(10);
    public static final long STARTUP_POLL_GRACE_NANOS = TimeUnit.SECONDS.toNanos(5);
    public static final long EXTERNAL_POLLER_SUPPRESS_NANOS = TimeUnit.SECONDS.toNanos(30);

    private enum PollState {
        IDLE,
        POLL_STATUS_NEXT
    }

    private final Logger logger = LoggerFactory.getLogger(BusController.class);
    private final boolean enabled;
    private final boolean pollingEnabled;
    private final long pollIntervalNanos;
    private final Predicate<byte[]> frameSender;
    private final @Nullable BusAckListener ackListener;
    private final LongSupplier nanoClock;
    private final long tokenTimeoutNanos;

    private final Object lock = new Object();
    private final Deque<PendingCommand> pendingCommands = new ArrayDeque<>();
    private volatile @Nullable Integer busAddress;
    private volatile long lastTokenNanos;
    private volatile long addressClaimedNanos;
    private volatile long lastExternalPollNanos;
    private volatile long lastPollCycleNanos;
    private volatile PollState pollState = PollState.IDLE;
    private volatile boolean externalPollerLogged;

    public BusController(boolean enabled, Predicate<byte[]> frameSender, @Nullable BusAckListener ackListener) {
        this(enabled, false, DEFAULT_POLL_INTERVAL_NANOS, frameSender, ackListener, System::nanoTime,
                DEFAULT_TOKEN_TIMEOUT_NANOS);
    }

    public BusController(boolean enabled, Predicate<byte[]> frameSender, @Nullable BusAckListener ackListener,
            LongSupplier nanoClock, long tokenTimeoutNanos) {
        this(enabled, false, DEFAULT_POLL_INTERVAL_NANOS, frameSender, ackListener, nanoClock, tokenTimeoutNanos);
    }

    public BusController(boolean enabled, boolean pollingEnabled, long pollIntervalNanos, Predicate<byte[]> frameSender,
            @Nullable BusAckListener ackListener, LongSupplier nanoClock, long tokenTimeoutNanos) {
        this.enabled = enabled;
        this.pollingEnabled = enabled && pollingEnabled;
        this.pollIntervalNanos = Math.max(TimeUnit.SECONDS.toNanos(1), pollIntervalNanos);
        this.frameSender = frameSender;
        this.ackListener = ackListener;
        this.nanoClock = nanoClock;
        this.tokenTimeoutNanos = tokenTimeoutNanos;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public boolean isPollingEnabled() {
        return pollingEnabled;
    }

    public @Nullable Integer getBusAddress() {
        return busAddress;
    }

    public int getPendingCommandCount() {
        synchronized (lock) {
            return pendingCommands.size();
        }
    }

    public boolean enqueue(PendingCommand command) {
        if (!enabled) {
            logger.warn("Ignoring command {}: control is disabled", command.getName());
            return false;
        }
        synchronized (lock) {
            pendingCommands.addLast(command);
        }
        logger.debug("Queued RS-485 command {}", command.getName());
        return true;
    }

    public void clear() {
        synchronized (lock) {
            pendingCommands.clear();
        }
        busAddress = null;
        lastTokenNanos = 0L;
        addressClaimedNanos = 0L;
        lastExternalPollNanos = 0L;
        lastPollCycleNanos = 0L;
        pollState = PollState.IDLE;
        externalPollerLogged = false;
    }

    /**
     * Processes an incoming CRC-verified frame for RS-485 bus arbitration.
     */
    public void onFrame(SwegonFrame frame) {
        if (!enabled) {
            return;
        }

        long now = nanoClock.getAsLong();
        Integer currentAddr = busAddress;
        if (currentAddr != null && (now - lastTokenNanos) > tokenTimeoutNanos) {
            logger.warn("Bus address 0x{} timed out; will re-register on next 0xAA beacon",
                    String.format("%02X", currentAddr));
            busAddress = null;
            addressClaimedNanos = 0L;
            pollState = PollState.IDLE;
            currentAddr = null;
        }

        // Detect external poller (e.g. Modbus gateway at 0x01) so we don't duplicate 0x10/0x11 polling
        if (frame.isPollResponse() && (currentAddr == null || frame.getDst() != currentAddr)) {
            lastExternalPollNanos = now;
            if (pollingEnabled && !externalPollerLogged) {
                logger.debug("External 0x10/0x11 poller detected at address 0x{}; pausing active polling",
                        String.format("%02X", frame.getDst()));
                externalPollerLogged = true;
            }
            return;
        }

        // 0xAA beacon from unit (0A -> FD): payload = [<NEXT_ADDR>, 0x0A]
        if (frame.getCtrl() == CTRL_REQUEST && frame.getSrc() == ADDR_UNIT && frame.getDst() == ADDR_BROADCAST
                && frame.getMsgType() == MSG_BEACON && frame.getPayloadLength() >= 2
                && frame.getPayloadUnsigned(1) == ADDR_UNIT) {
            if (currentAddr == null) {
                int nextAddr = frame.getPayloadUnsigned(0);
                if (nextAddr >= ADDR_SLAVE_MIN && nextAddr <= ADDR_SLAVE_MAX) {
                    if (frameSender.test(SwegonFrames.buildClaimAddress(nextAddr))) {
                        busAddress = nextAddr;
                        lastTokenNanos = now;
                        addressClaimedNanos = now;
                        pollState = PollState.IDLE;
                        logger.info("Claimed Swegon RS-485 bus address 0x{}", String.format("%02X", nextAddr));
                    } else {
                        logger.debug("Failed to transmit 0xAA claim for bus address 0x{}",
                                String.format("%02X", nextAddr));
                    }
                }
            }
            return;
        }

        if (currentAddr == null || frame.getSrc() != ADDR_UNIT || frame.getDst() != currentAddr) {
            return;
        }

        // 0xA0 token grant from unit (0A -> <MY_ADDR>)
        if (frame.getCtrl() == CTRL_REQUEST && frame.getMsgType() == MSG_TOKEN_GRANT) {
            lastTokenNanos = now;
            byte[] pduToSend = null;
            String cmdName = null;
            int remainingRetries = 0;
            synchronized (lock) {
                while (!pendingCommands.isEmpty()) {
                    PendingCommand cmd = pendingCommands.peekFirst();
                    if (cmd.getRetries() > 0) {
                        cmd.decrementRetries();
                        pduToSend = cmd.buildPdu(currentAddr);
                        cmdName = cmd.getName();
                        remainingRetries = cmd.getRetries();
                        break;
                    }
                    logger.warn("Failed RS-485 command {}: no ACK received after retries", cmd.getName());
                    pendingCommands.removeFirst();
                }
            }
            if (pduToSend != null) {
                logger.debug("Sending RS-485 command {} on token 0x{} (retries left={})", cmdName,
                        String.format("%02X", currentAddr), remainingRetries);
                frameSender.test(pduToSend);
            } else {
                byte[] pollPdu = nextPollPduIfDue(currentAddr, now);
                if (pollPdu != null) {
                    logger.debug("Sending active poll 0x{} on token 0x{}", String.format("%02X", pollPdu[6] & 0xFF),
                            String.format("%02X", currentAddr));
                    frameSender.test(pollPdu);
                } else {
                    logger.trace("Releasing idle token 0x{}", String.format("%02X", currentAddr));
                    frameSender.test(SwegonFrames.buildTokenRelease(currentAddr));
                }
            }
            return;
        }

        // Ignore our own 0x10/0x11 poll responses in the write-command ACK matcher
        if (frame.isPollResponse()) {
            return;
        }

        // Command ACK from unit (0A -> <MY_ADDR>): payload[0] == ACK_OK (0x01)
        if (frame.getCtrl() == CTRL_RESPONSE && frame.getPayloadLength() >= 1
                && frame.getPayloadUnsigned(0) == ACK_OK) {
            PendingCommand matchedCmd = null;
            synchronized (lock) {
                PendingCommand head = pendingCommands.peekFirst();
                if (head != null && head.getExpectedMsgType() == frame.getMsgType()
                        && (frame.getFlag() & head.getExpectedFlagMask()) != 0) {
                    matchedCmd = pendingCommands.removeFirst();
                }
            }

            if (frame.getMsgType() == MSG_SET_MODE_FAN && frame.getPayloadLength() >= 3) {
                int confirmedMode = frame.getPayloadUnsigned(1);
                int confirmedSpeed = frame.getPayloadUnsigned(2) & 0x0F;
                if (matchedCmd != null) {
                    logger.debug("Confirmed {} (mode={}, fanSpeed={})", matchedCmd.getName(), confirmedMode,
                            confirmedSpeed);
                }
                BusAckListener listener = ackListener;
                if (listener != null) {
                    listener.onModeFanConfirmed(confirmedMode, confirmedSpeed);
                }
            } else if (matchedCmd != null) {
                logger.debug("Confirmed {}", matchedCmd.getName());
            }
        }
    }

    private byte @Nullable [] nextPollPduIfDue(int addr, long now) {
        if (!pollingEnabled) {
            return null;
        }
        if ((now - addressClaimedNanos) < STARTUP_POLL_GRACE_NANOS) {
            return null;
        }
        long lastExternal = this.lastExternalPollNanos;
        if (lastExternal != 0L && (now - lastExternal) < EXTERNAL_POLLER_SUPPRESS_NANOS) {
            pollState = PollState.IDLE;
            return null;
        }
        if (externalPollerLogged) {
            logger.debug("External poller silent for >30s; resuming active 0x10/0x11 polling");
            externalPollerLogged = false;
        }

        if (pollState == PollState.POLL_STATUS_NEXT) {
            pollState = PollState.IDLE;
            lastPollCycleNanos = now;
            return SwegonFrames.buildPollStatus(addr);
        }

        if (lastPollCycleNanos == 0L || (now - lastPollCycleNanos) >= pollIntervalNanos) {
            pollState = PollState.POLL_STATUS_NEXT;
            return SwegonFrames.buildPollTemps(addr);
        }

        return null;
    }
}
