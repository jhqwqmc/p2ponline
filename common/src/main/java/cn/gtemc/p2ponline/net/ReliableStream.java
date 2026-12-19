package cn.gtemc.p2ponline.net;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

final class ReliableStream implements AutoCloseable {
    // DATA | sequence | bytes, or ACK | first unwritten sequence | buffered bitmap
    // Big-endian longs with bit i tracking the first unwritten sequence plus i
    private static final byte DATA = 1;
    private static final byte ACK = 2;
    private static final int MAX_PACKET = 1120;
    private static final int WINDOW = Long.SIZE;
    private static final int HEADER = 1 + Long.BYTES;
    private static final int ACK_SIZE = HEADER + Long.BYTES;
    private static final long MIN_RTO = TimeUnit.MILLISECONDS.toNanos(80);
    private static final long MAX_RTO = TimeUnit.SECONDS.toNanos(2);
    private static final long STALL = TimeUnit.SECONDS.toNanos(30);
    private final Socket tcp;
    private final InputStream input;
    private final OutputStream output;
    private final Consumer<byte[]> send;
    private final Runnable onClosed;
    private final Consumer<String> playerName;
    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final BlockingQueue<Runnable> events = new LinkedBlockingQueue<>(4 * WINDOW);
    private final BlockingQueue<byte[]> writes = new ArrayBlockingQueue<>(WINDOW);
    private final Semaphore space = new Semaphore(WINDOW);
    private final Thread reader;
    private final Thread writer;
    private final Thread protocol;
    // Only the protocol thread changes the windows, timers and congestion state
    private final Segment[] outbound = new Segment[WINDOW];
    private final byte[][] inbound = new byte[WINDOW][];
    private long base;
    private long next;
    private long tail;
    private long sacked;
    private long lastProgress;
    private double congestionWindow = 10;
    private double slowStartLimit = WINDOW;
    private long recoveryEnd;
    private long smoothedRtt;
    private long variation;
    private long rto = TimeUnit.MILLISECONDS.toNanos(350);
    private boolean eof;
    private volatile long uploaded;
    private volatile long downloaded;
    private volatile long retries;
    private volatile int rttMillis;
    private volatile int inFlight;
    private long written;
    private long queued;
    private long buffered;
    private boolean ackDue;

    ReliableStream(Socket tcp, Consumer<byte[]> send, Runnable onClosed, Consumer<String> playerName) throws IOException {
        this.tcp = tcp;
        this.send = send;
        this.onClosed = onClosed;
        this.playerName = playerName;
        tcp.setTcpNoDelay(true);
        input = tcp.getInputStream();
        output = tcp.getOutputStream();
        reader = worker("read", this::readTcp);
        writer = worker("write", this::writeTcp);
        protocol = worker("stream", this::runProtocol);
    }

    private static int slot(long sequence) {
        return (int) (sequence % WINDOW);
    }

    private Thread worker(String role, Task task) {
        Thread thread = new Thread(() -> {
            try {
                task.run();
            } catch (IOException | InterruptedException e) {
                close();
            } catch (RuntimeException | Error e) {
                close();
                throw e;
            }
        }, "p2p-" + role);
        thread.setDaemon(true);
        return thread;
    }

    void start() {
        if (started.compareAndSet(false, true) && !closed.get()) {
            protocol.start();
            writer.start();
            reader.start();
        }
    }

    void receive(byte[] packet) {
        if (closed.get() || packet.length <= HEADER || packet.length > MAX_PACKET) {
            return;
        }
        byte[] copy = packet.clone();
        // A full queue drops the packet so one player cannot stall the room
        events.offer(() -> handlePacket(copy));
    }

    private void readTcp() throws IOException, InterruptedException {
        byte[] buf = new byte[MAX_PACKET];
        while (!closed.get()) {
            space.acquire();
            int n = input.read(buf, HEADER, MAX_PACKET - HEADER);
            if (n < 0) {
                events.put(() -> eof = true);
                return;
            }
            byte[] bytes = Arrays.copyOf(buf, HEADER + n);
            events.put(() -> {
                ByteBuffer.wrap(bytes).put(DATA).putLong(tail);
                outbound[slot(tail++)] = new Segment(bytes);
            });
        }
    }

    private void writeTcp() throws IOException, InterruptedException {
        PlayerName login = playerName == null ? null : new PlayerName();
        while (!closed.get()) {
            byte[] bytes = writes.take();
            output.write(bytes, HEADER, bytes.length - HEADER);
            downloaded += bytes.length - HEADER;
            if (login != null) {
                String name = login.accept(bytes, HEADER, bytes.length - HEADER);
                if (name != null) {
                    playerName.accept(name);
                }
                if (login.done()) {
                    login = null;
                }
            }
            events.put(() -> {
                written++;
                buffered >>>= 1;
                ackDue = true;
            });
        }
    }

    private void runProtocol() throws InterruptedException {
        long wait = Long.MAX_VALUE;
        while (!closed.get()) {
            Runnable event = events.poll(wait, TimeUnit.NANOSECONDS);
            if (event != null) {
                event.run();
                // Batching at most one window of ACKs leaves time for retransmissions
                for (int i = 1; i < WINDOW && (event = events.poll()) != null; i++) {
                    event.run();
                }
            }
            if (ackDue) {
                send.accept(ByteBuffer.allocate(ACK_SIZE).put(ACK).putLong(written).putLong(buffered).array());
                ackDue = false;
            }
            long now = System.nanoTime();
            if ((eof && base == tail) || (base < next && now - lastProgress >= STALL)) {
                close();
                return;
            }
            wait = transmit(now);
            inFlight = (int) (next - base);
        }
    }

    private void handlePacket(byte[] bytes) {
        ByteBuffer packet = ByteBuffer.wrap(bytes);
        byte kind = packet.get();
        long sequence = packet.getLong();
        if (sequence < 0) return;
        if (kind == ACK && bytes.length == ACK_SIZE) {
            acknowledge(sequence, packet.getLong());
        } else if (kind == DATA) {
            long offset = sequence - written;
            if (offset < 0 || offset >= WINDOW || (buffered & (1L << offset)) != 0) {
                ackDue = true; // A duplicate may probe for a lost cumulative ACK
                return;
            }
            if (sequence != queued) {
                ackDue = true;
            }
            buffered |= 1L << offset;
            inbound[slot(sequence)] = bytes;
            // An active write still occupies its receive slot
            while (inbound[slot(queued)] != null) {
                writes.add(inbound[slot(queued)]);
                inbound[slot(queued++)] = null;
            }
        }
    }

    private void acknowledge(long ack, long mask) {
        if (ack < base || ack > next) return;
        int advanced = (int) (ack - base);
        if (advanced > 0) {
            lastProgress = System.nanoTime();
            Segment last = outbound[slot(ack - 1)];
            if (!last.retransmitted) {
                sampleRtt(lastProgress - last.sentAt);
            }
            while (base < ack) {
                outbound[slot(base++)] = null;
                congestionWindow = Math.min(WINDOW, congestionWindow +
                        (congestionWindow < slowStartLimit ? 1 : 1 / congestionWindow));
            }
            space.release(advanced);
            sacked = advanced == WINDOW ? 0 : sacked >>> advanced;
        }
        // ACK bits beyond the last sent segment are invalid
        int outstanding = (int) (next - base);
        sacked |= outstanding == WINDOW ? mask : mask & ((1L << outstanding) - 1);
    }

    private void sampleRtt(long sample) {
        if (smoothedRtt == 0) {
            smoothedRtt = sample;
            variation = sample / 2;
        } else {
            variation = (3 * variation + Math.abs(smoothedRtt - sample)) / 4;
            smoothedRtt = (7 * smoothedRtt + sample) / 8;
        }
        rto = Math.max(MIN_RTO, Math.min(MAX_RTO, smoothedRtt + 4 * variation));
        rttMillis = Math.max(1, (int) TimeUnit.NANOSECONDS.toMillis(smoothedRtt));
    }

    // Nanoseconds until the next send deadline
    private long transmit(long now) {
        long wait = base == next ? Long.MAX_VALUE : STALL - (now - lastProgress);
        int laterReceived = Long.bitCount(sacked);
        for (long seq = base; seq < next; seq++) {
            boolean received = (sacked & (1L << (seq - base))) != 0;
            if (received) {
                laterReceived--;
                if (seq != base) continue; // The oldest segment may need a retry after a lost ACK
            }
            Segment segment = outbound[slot(seq)];
            long remaining = segment.timeout - (now - segment.sentAt);
            boolean gap = !received && !segment.retransmitted && laterReceived >= 3;
            if (remaining <= 0 || gap) {
                if (!received && seq >= recoveryEnd) {
                    congestionWindow = slowStartLimit = Math.max(2, congestionWindow / 2);
                    recoveryEnd = next;
                }
                segment.retransmitted = true;
                retries++;
                segment.sentAt = now;
                remaining = segment.timeout = Math.min(MAX_RTO, 2 * segment.timeout);
                send.accept(segment.bytes);
            }
            wait = Math.min(wait, remaining);
        }
        while (next < tail && next - base < (int) congestionWindow) {
            if (base == next) {
                lastProgress = now;
            }
            Segment segment = outbound[slot(next++)];
            segment.sentAt = now;
            segment.timeout = rto;
            uploaded += segment.bytes.length - HEADER;
            send.accept(segment.bytes);
            wait = Math.min(wait, rto);
        }
        return wait;
    }

    // Only first transmissions and completed TCP writes count toward payload totals
    long uploaded() {
        return uploaded;
    }

    long downloaded() {
        return downloaded;
    }

    String statistics() {
        return " rttMs=" + rttMillis + " sentBytes=" + uploaded + " receivedBytes=" + downloaded
                + " retransmits=" + retries + " inFlight=" + inFlight;
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        try {
            tcp.close();
        } catch (IOException ignored) {
            // A failed TCP close still requires worker shutdown
        }
        if (reader != Thread.currentThread()) {
            reader.interrupt();
        }
        if (writer != Thread.currentThread()) {
            writer.interrupt();
        }
        if (protocol != Thread.currentThread()) {
            protocol.interrupt();
        }
        onClosed.run();
    }

    @FunctionalInterface
    private interface Task {
        void run() throws IOException, InterruptedException;
    }

    private static final class Segment {
        final byte[] bytes;
        long sentAt;
        long timeout;
        boolean retransmitted;

        Segment(byte[] bytes) {
            this.bytes = bytes;
        }
    }
}
