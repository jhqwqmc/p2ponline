package cn.gtemc.p2ponline.net;

import cn.gtemc.p2ponline.config.ConfigFiles;
import cn.gtemc.p2ponline.net.NodeChecks.Target;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class NodeDirectory {
    private static final Logger LOGGER = Logger.getLogger("p2ponline");
    private static final AtomicBoolean SAVE_SCHEDULED = new AtomicBoolean();
    private static final AtomicBoolean REQUESTED = new AtomicBoolean(true);
    private static final AtomicBoolean CHECKING = new AtomicBoolean();
    private static final Map<Category, Group> GROUPS = new EnumMap<>(Category.class);
    private static volatile boolean joining;
    private static volatile boolean plaintext;

    static {
        for (Category kind : Category.values()) {
            GROUPS.put(kind, new Group(kind));
        }
    }

    private NodeDirectory() {
    }

    public static Status status(Category kind) {
        return GROUPS.get(kind).view();
    }

    public static void test(Category kind) {
        GROUPS.get(kind).test(false);
    }

    public static void quickTest(Category kind) {
        GROUPS.get(kind).test(true);
    }

    public static void update(Category kind) {
        GROUPS.get(kind).update();
    }

    public static void reset(Category kind) {
        GROUPS.get(kind).reset();
    }

    public static void cancel(Category kind) {
        GROUPS.get(kind).cancel();
    }

    public static boolean allowPlaintext() {
        return plaintext;
    }

    public static void allowPlaintext(boolean allow) {
        GROUPS.get(Category.SIGNAL).setPlaintext(allow);
    }

    // Keep disk and network I/O off the client thread
    public static void clientTick(boolean connecting) {
        joining = connecting;
        if (REQUESTED.get() && CHECKING.compareAndSet(false, true)) {
            Routes.worker("background-checks", NodeDirectory::recheck);
        }
    }

    // One worker rotates through services and stages results until the first pass finishes
    // Manual checks take precedence within their category
    private static void recheck() {
        Map<Category, BackgroundChecks> batches = new EnumMap<>(Category.class);
        try {
            if (!Data.BACKGROUND_TESTS) {
                REQUESTED.set(false);
                return;
            }
            boolean delayed = false;
            boolean probed = false;
            boolean work;
            do {
                // Quick checks may finish while another category is still running
                if (REQUESTED.getAndSet(false)) {
                    for (Group group : GROUPS.values()) {
                        BackgroundChecks plan = group.beginBackground();
                        if (plan != null) {
                            batches.put(group.kind, plan);
                        }
                    }
                }
                if (batches.isEmpty()) return;
                if (!delayed) {
                    Thread.sleep(15_000);
                    delayed = true;
                }
                work = false;
                for (Map.Entry<Category, BackgroundChecks> entry : batches.entrySet()) {
                    Group group = GROUPS.get(entry.getKey());
                    BackgroundChecks batch = entry.getValue();
                    if (group.background != batch || batch.finished()) continue;
                    if (probed) {
                        Thread.sleep(1_000);
                    }
                    while (joining && group.background == batch) {
                        Thread.sleep(1_000);
                    }
                    if (group.background != batch) continue;
                    Target target = batch.next(Data.TIMES);
                    if (target == null) {
                        group.progress(batch);
                        continue;
                    }
                    if (group.background != batch) continue;
                    long ms = target.measure();
                    if (Thread.interrupted()) throw new InterruptedException();
                    probed = true;
                    synchronized (Data.PENDING) {
                        if (group.background != batch) continue;
                        batch.record(Data.PENDING, target, ms);
                    }
                    // Save each result before showing it so short sessions still make progress
                    Data.PENDING.saveAutomatically();
                    group.progress(batch);
                    work = true;
                }
            } while (work || REQUESTED.get());

            List<String> completed = new ArrayList<>();
            List<Category> finished = new ArrayList<>();
            synchronized (Data.PENDING) {
                for (Map.Entry<Category, BackgroundChecks> entry : batches.entrySet()) {
                    if (GROUPS.get(entry.getKey()).background != entry.getValue()) continue;
                    completed.addAll(entry.getValue().completedKeys());
                    finished.add(entry.getKey());
                }
                Data.PENDING.publishTo(Data.TIMES, completed);
                for (Category kind : finished) {
                    Data.TIMES.markCompleted(kind);
                }
            }
            if (!completed.isEmpty()) {
                SAVE_SCHEDULED.set(false);
                if (Data.TIMES.saveAutomatically()) {
                    Data.PENDING.saveAutomatically();
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            try {
                for (Map.Entry<Category, BackgroundChecks> entry : batches.entrySet()) {
                    GROUPS.get(entry.getKey()).finishBackground(entry.getValue());
                }
            } finally {
                CHECKING.set(false);
            }
        }
    }

    static Status snapshot(Phase phase, List<Target> targets, Map<String, Long> results, int finished,
                           int total, int successful, long fastest) {
        return snapshot(phase, targets, results, finished, total, successful, fastest, false, total == 0 && results.isEmpty());
    }

    static Status snapshot(Phase phase, List<Target> targets, Map<String, Long> results, int finished,
                           int total, int successful, long fastest, boolean background, boolean defaults) {
        List<Entry> rows = new ArrayList<>(targets.size());
        int cached = 0;
        for (Target node : targets) {
            long time = results.getOrDefault(node.key, 0L);
            if (time != 0) {
                cached++;
            }
            if ((total == 0 || background) && time > 0) {
                successful++;
                if (fastest == 0 || time < fastest) {
                    fastest = time;
                }
            }
            rows.add(new Entry(node.protocol, node.endpoint, time, defaults && time == 0 && FirstRunNodes.BUNDLED.preferred(node.key)));
        }
        // Keep rows under the pointer stable during automatic checks
        if (!background) {
            rows.sort(Comparator.comparingInt(Entry::sortGroup).thenComparingLong(row -> row.millis));
        }
        return new Status(phase, rows, cached, finished, total, successful, fastest, background);
    }

    private static Map<String, Long> cached(List<Target> targets) {
        return Data.TIMES.snapshot(keys(targets));
    }

    private static List<String> keys(List<Target> targets) {
        List<String> keys = new ArrayList<>(targets.size());
        for (Target target : targets) {
            keys.add(target.key);
        }
        return keys;
    }

    static List<Target> targets(Category kind) {
        List<Target> nodes = new ArrayList<>();
        switch (kind) {
            case SIGNAL:
                for (SignalEndpoint endpoint : signalCandidates()) {
                    nodes.add(new Target(endpoint.key, endpoint.protocol, endpoint.endpoint, () -> {
                        endpoint.probe();
                        return true;
                    }));
                }
                break;
            case STUN:
                for (String endpoint : stunCandidates()) {
                    nodes.add(new Target("stun://" + endpoint, "STUN", endpoint, () -> Stun.test(endpoint)));
                }
                break;
            case RELAY:
                for (String host : relayCandidates()) {
                    nodes.add(new Target(relayKey(host), RelayCatalog.protocol(host), host, () -> RelayCatalog.probe(host)));
                }
                break;
            default:
                throw new AssertionError(kind);
        }
        return nodes;
    }

    static List<String> stunCandidates() {
        String manual = System.getProperty("p2ponline.stun");
        Map<String, String> keys = new LinkedHashMap<>();
        if (manual == null || Data.CUSTOM_ONLY) {
            if (!Data.CUSTOM_ONLY) {
                for (String endpoint : Arrays.asList("stun.cloudflare.com:3478", "stunserver2025.stunprotocol.org:3478",
                        "stun.nextcloud.com:3478")) {
                    keys.put("stun://" + endpoint, endpoint);
                }
            }
            for (String endpoint : Data.list.stun) {
                keys.put("stun://" + endpoint, endpoint);
            }
        } else {
            for (String node : manual.split(",")) {
                if (!node.trim().isEmpty()) {
                    keys.put("stun://" + node.trim(), node.trim());
                }
            }
        }
        return ranked(keys, Data.TIMES, Category.STUN);
    }

    static List<SignalEndpoint> signalCandidates() {
        return signals(Data.list, plaintext, Data.TIMES);
    }

    static List<SignalEndpoint> signals(NodeCatalog catalog, boolean allowPlaintext, NodeTimings times) {
        Map<String, SignalEndpoint> endpoints = new LinkedHashMap<>();
        for (String host : Arrays.asList("broker-cn.emqx.io", "broker.emqx.io", "broker.hivemq.com")) {
            String url = "mqtts://" + host + ":8883";
            for (SignalEndpoint e : catalog.signals) {
                if (url.equals(e.url)) {
                    endpoints.put(e.key, e);
                }
            }
        }
        for (String url : Arrays.asList("wss://relay.nostr.net", "wss://relay.damus.io", "wss://nos.lol", "wss://relay.primal.net",
                "wss://tracker.webtorrent.dev", "wss://tracker.openwebtorrent.com")) {
            for (SignalEndpoint e : catalog.signals) {
                if (url.equals(e.url)) {
                    endpoints.put(e.key, e);
                }
            }
        }
        for (SignalEndpoint e : catalog.signals) {
            if (!e.plaintext || allowPlaintext) {
                endpoints.put(e.key, e);
            }
        }
        return ranked(endpoints, times, Category.SIGNAL);
    }

    static String relayKey(String host) {
        return RelayCatalog.key(host);
    }

    static List<String> relayCandidates() {
        Map<String, String> keys = new LinkedHashMap<>();
        for (String host : Data.relays) {
            keys.put(relayKey(host), host);
        }
        if (Data.CUSTOM_ONLY || IrohRelay.SERVERS == IrohRelay.DEFAULT_SERVERS) {
            for (String host : Data.CUSTOM.relays) {
                keys.put(relayKey(host), host);
            }
        }
        return ranked(keys, Data.TIMES, Category.RELAY);
    }

    private static boolean customList(Category kind) {
        return Data.CUSTOM_ONLY || kind == Category.STUN && System.getProperty("p2ponline.stun") != null
                || kind == Category.RELAY && IrohRelay.SERVERS != IrohRelay.DEFAULT_SERVERS;
    }

    private static <T> List<T> ranked(Map<String, T> keyed, NodeTimings times, Category kind) {
        List<String> keys = new ArrayList<>(keyed.keySet());
        boolean checking = GROUPS.get(kind).background != null;
        if ((checking || !times.preferLocal(keys)) && !customList(kind)) {
            FirstRunNodes.BUNDLED.order(keys);
        }
        List<T> ordered = new ArrayList<>(keyed.size());
        for (String key : checking ? keys : times.ranked(keys)) {
            ordered.add(keyed.get(key));
        }
        return ordered;
    }

    static long elapsed(long start) {
        return Math.max(1, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
    }

    static void measured(String key, long millis) {
        Data.TIMES.measured(key, millis);
        scheduleSave();
    }

    private static void scheduleSave() {
        if (!Data.TIMES.writeFailed() && SAVE_SCHEDULED.compareAndSet(false, true)) {
            Routes.worker("save-nodes", NodeDirectory::flush);
        }
    }

    private static void flush() {
        try {
            Thread.sleep(700);
        } catch (InterruptedException done) {
            SAVE_SCHEDULED.set(false);
            Thread.currentThread().interrupt();
            return;
        }
        // An explicit save may already have included this batch
        if (!SAVE_SCHEDULED.getAndSet(false)) return;
        Data.TIMES.saveAutomatically();
        for (Group group : GROUPS.values()) {
            group.changed();
        }
    }

    private static void saveTimings() throws IOException {
        SAVE_SCHEDULED.set(false);
        Data.TIMES.save();
    }

    public enum Category {
        SIGNAL, STUN, RELAY
    }

    public enum Phase {
        LOADING, IDLE, UPDATING, UPDATED, UPDATE_FAILED, PARTIAL_UPDATE, RESETTING, RESET,
        RESET_FAILED, TESTING, DONE, CACHE_FAILED, CANCELLED
    }

    public static final class Entry {
        public final String protocol;
        public final String endpoint;
        public final long millis; // 0 if untested, -1 on failure
        public final boolean recommended; // Bundled preference until the first local measurement

        Entry(String protocol, String endpoint, long millis, boolean recommended) {
            this.protocol = protocol;
            this.endpoint = endpoint;
            this.millis = millis;
            this.recommended = recommended;
        }

        private int sortGroup() {
            if (millis > 0) return 0;
            if (recommended) return 1;
            return millis < 0 ? 2 : 3;
        }
    }

    public static final class Status {
        public final Phase phase;
        public final int candidates;
        public final int cached;
        public final int finished;
        public final int total;
        public final int successful;
        public final int recommended;
        public final boolean background;
        public final long fastest;
        public final List<Entry> entries;

        Status(Phase phase, List<Entry> entries, int cached, int finished, int total, int successful, long fastest,
               boolean background) {
            this.phase = phase;
            this.entries = Collections.unmodifiableList(entries);
            this.candidates = entries.size();
            this.cached = cached;
            this.finished = finished;
            this.total = total;
            this.successful = successful;
            this.fastest = fastest;
            this.background = background;
            int count = 0;
            for (Entry entry : entries) {
                if (entry.recommended) {
                    count++;
                }
            }
            this.recommended = count;
        }

        public boolean busy() {
            return phase == Phase.LOADING || phase == Phase.UPDATING || phase == Phase.RESETTING || phase == Phase.TESTING;
        }
    }

    // Initialize off the render thread to avoid disk and network I/O
    private static final class Data {
        static final Path PATH = ConfigFiles.CLIENT.resolveSibling("nodes");
        static final boolean CUSTOM_ONLY = customOnly();
        static final NodeTimings TIMES = new NodeTimings(PATH);
        static final NodeTimings PENDING = NodeTimings.pending(PATH);
        static final CustomNodes CUSTOM = new CustomNodes(PATH);
        static final boolean BACKGROUND_TESTS = !"false".equalsIgnoreCase(System.getProperty("p2ponline.backgroundTests"));
        static volatile NodeCatalog list = loadLists();
        static volatile List<String> relays = loadRelays();

        static {
            plaintext = "true".equals(NodeUpdates.read(PATH, NodeUpdates.PLAIN_FILE, 16).trim());
        }

        private static boolean customOnly() {
            try {
                return ConfigFiles.customOnly(ConfigFiles.read(ConfigFiles.CLIENT));
            } catch (NoSuchFileException e) {
                return false;
            } catch (IOException | RuntimeException e) {
                LOGGER.log(Level.WARNING, "Could not read client.toml, disabling public nodes", e);
                return true;
            }
        }

        private static List<String> loadRelays() {
            return CUSTOM_ONLY ? Collections.emptyList() : RelayCatalog.load(PATH);
        }

        private static NodeCatalog loadLists() {
            if (CUSTOM_ONLY) return CUSTOM.catalog();
            return CUSTOM.includeIn(FirstRunNodes.BUNDLED.includeIn(NodeUpdates.load(PATH)));
        }

        static synchronized void reloadLists() {
            list = loadLists();
        }
    }

    private static final class Group {
        final Category kind;
        volatile Status current = new Status(Phase.LOADING, Collections.emptyList(), 0, 0, 0, 0, 0, false);
        private volatile BackgroundChecks background;
        private volatile boolean manual;
        private volatile int revision;
        private Set<String> beforeUpdate = Collections.emptySet();
        private Thread job;
        private boolean cancellable;
        private long lastLoad;

        Group(Category kind) {
            this.kind = kind;
        }

        BackgroundChecks beginBackground() {
            int version = revision;
            if (manual || background != null || Data.TIMES.completed(kind)) {
                return null;
            }
            List<Target> nodes = targets(kind);
            if (nodes.isEmpty()) return null;
            BackgroundChecks batch = new BackgroundChecks(nodes, Data.TIMES, Data.PENDING, customList(kind));
            if (!batch.needed()) {
                // A complete pre-v2 cache needs no new probes
                synchronized (Data.PENDING) {
                    if (!manual && revision == version) {
                        Data.TIMES.markCompleted(kind);
                        scheduleSave();
                    }
                }
                return null;
            }
            Status first = batch.status();
            synchronized (this) {
                if (manual || version != revision) return null;
                background = batch;
                current = first;
                return batch;
            }
        }

        void progress(BackgroundChecks batch) {
            Status next = batch.status();
            synchronized (this) {
                if (background == batch) {
                    current = next;
                }
            }
        }

        void finishBackground(BackgroundChecks batch) {
            synchronized (this) {
                if (background != batch) return;
                background = null;
            }
            changed();
        }

        synchronized Status view() {
            if (job == null && background == null && (current.phase == Phase.LOADING
                    || System.nanoTime() - lastLoad > TimeUnit.MINUTES.toNanos(1))) {
                start(false, () -> showCache(Phase.IDLE));
            }
            return current;
        }

        private void start(boolean canCancel, Runnable task) {
            cancellable = canCancel;
            job = new Thread(() -> {
                try {
                    task.run();
                } catch (RuntimeException failure) {
                    LOGGER.log(Level.WARNING, "Failed to process " + kind + " nodes", failure);
                    current = state(Phase.CACHE_FAILED);
                } finally {
                    synchronized (Group.this) {
                        lastLoad = System.nanoTime();
                        job = null;
                    }
                }
            }, "p2ponline-nodes-" + kind.name());
            job.setDaemon(true);
            job.start();
        }

        private Status state(Phase phase) {
            Status s = current;
            return new Status(phase, s.entries, s.cached, 0, 0, s.successful, s.fastest, false);
        }

        private boolean startManual(Phase phase) {
            if (job != null) return false;
            manual = true;
            background = null;
            revision++;
            current = state(phase);
            return true;
        }

        private void resumeChecks() {
            manual = false;
            REQUESTED.set(true);
        }

        synchronized void test(boolean quick) {
            if (startManual(Phase.TESTING)) {
                start(true, () -> run(quick));
            }
        }

        synchronized void update() {
            if (Data.CUSTOM_ONLY) return;
            if (!startManual(Phase.UPDATING)) return;
            start(true, () -> {
                Phase outcome = Phase.UPDATED;
                Set<String> previous = new HashSet<>();
                for (Target target : targets(kind)) {
                    previous.add(target.key);
                }
                try {
                    if (kind == Category.RELAY) {
                        Data.relays = RelayCatalog.refresh(Data.PATH);
                    } else {
                        if (!NodeUpdates.refresh(Data.PATH, kind)) {
                            outcome = Phase.PARTIAL_UPDATE;
                        }
                        Data.reloadLists();
                    }
                    beforeUpdate = previous;
                } catch (IOException | RuntimeException failure) {
                    if (!Thread.currentThread().isInterrupted()) {
                        LOGGER.log(Level.WARNING, "Could not update " + kind + " nodes", failure);
                    }
                    outcome = Phase.UPDATE_FAILED;
                }
                synchronized (this) {
                    cancellable = false;
                    if (Thread.interrupted()) {
                        outcome = Phase.CANCELLED;
                    }
                }
                showCache(outcome);
            });
        }

        synchronized void reset() {
            if (!startManual(Phase.RESETTING)) return;
            start(false, () -> {
                try {
                    List<String> keys = new ArrayList<>();
                    if (kind == Category.SIGNAL) {
                        for (SignalEndpoint node : Data.list.signals) {
                            keys.add(node.key);
                        }
                    } else {
                        for (Target target : targets(kind)) {
                            keys.add(target.key);
                        }
                    }
                    NodeUpdates.reset(Data.PATH, kind);
                    if (kind == Category.RELAY) {
                        Data.relays = Data.loadRelays();
                    } else {
                        if (kind == Category.SIGNAL) {
                            plaintext = false;
                        }
                        Data.reloadLists();
                    }
                    beforeUpdate = Collections.emptySet();
                    synchronized (Data.PENDING) {
                        Data.TIMES.reset(kind, keys);
                        Data.PENDING.forget(keys);
                    }
                    saveTimings();
                    Data.PENDING.save();
                    showCache(Phase.RESET);
                } catch (IOException | RuntimeException failure) {
                    LOGGER.log(Level.WARNING, "Could not reset " + kind + " nodes", failure);
                    showCache(Phase.RESET_FAILED);
                }
            });
        }

        synchronized void cancel() {
            if (job != null && cancellable) {
                job.interrupt();
            }
        }

        synchronized void setPlaintext(boolean value) {
            if (current.phase == Phase.LOADING || plaintext == value || !startManual(Phase.IDLE)) {
                return;
            }
            plaintext = value;
            start(false, () -> {
                try {
                    NodeUpdates.save(Data.PATH, NodeUpdates.PLAIN_FILE, Boolean.toString(value).getBytes(StandardCharsets.US_ASCII));
                    showCache(Phase.IDLE);
                    resumeChecks();
                } catch (IOException | SecurityException failure) {
                    LOGGER.log(Level.WARNING, "Could not save " + NodeUpdates.PLAIN_FILE, failure);
                    showCache(Phase.CACHE_FAILED);
                }
            });
        }

        // Cache refreshes leave the page available for manual checks and settings
        void changed() {
            Status previous = current;
            if (background != null || previous.phase != Phase.IDLE && previous.phase != Phase.CACHE_FAILED) {
                return;
            }
            Status next = cacheView(Phase.IDLE);
            synchronized (this) {
                if (job == null && current == previous) {
                    current = next;
                }
            }
        }

        void showCache(Phase phase) {
            Status next = cacheView(phase);
            synchronized (this) {
                if (background == null) {
                    current = next;
                }
            }
        }

        private Status cacheView(Phase phase) {
            if (phase == Phase.IDLE && (Data.TIMES.writeFailed() || Data.PENDING.writeFailed())) {
                phase = Phase.CACHE_FAILED;
            }
            List<Target> targets = targets(kind);
            boolean defaults = !Data.TIMES.hasLocal(keys(targets));
            return snapshot(phase, targets, cached(targets), 0, 0, 0, 0, false, defaults && !customList(kind));
        }

        void run(boolean quick) {
            Phase outcome = Phase.DONE;
            List<Target> nodes = targets(kind);
            List<Target> batch = quick ? NodeChecks.quick(kind, nodes, beforeUpdate) : NodeChecks.interleave(nodes);
            beforeUpdate = Collections.emptySet();
            Progress progress = new Progress(nodes, batch.size());
            current = progress.status(Phase.TESTING);
            try {
                NodeChecks.run(batch, kind == Category.STUN ? 4 : 3, (node, duration) -> {
                    progress.add(node, duration);
                    if (progress.finished < 8 || System.nanoTime() - progress.published >= TimeUnit.MILLISECONDS.toNanos(200)) {
                        current = progress.status(Phase.TESTING);
                    }
                });
            } catch (InterruptedException stopped) {
                outcome = Phase.CANCELLED;
            }
            synchronized (this) {
                cancellable = false;
                if (Thread.interrupted()) {
                    outcome = Phase.CANCELLED;
                }
            }
            // Completed results survive cancellation
            try {
                boolean complete = outcome == Phase.DONE && !nodes.isEmpty() && progress.finished == nodes.size();
                if (complete) {
                    Data.TIMES.markCompleted(kind);
                }
                saveTimings();
                if (complete) {
                    Data.PENDING.forget(keys(nodes));
                }
                if (complete || Data.PENDING.writeFailed()) {
                    Data.PENDING.save();
                }
            } catch (IOException | SecurityException unavailable) {
                LOGGER.log(Level.WARNING, "Could not save " + kind + " timings", unavailable);
                outcome = Phase.CACHE_FAILED;
            }
            current = progress.status(outcome);
            if (quick && outcome == Phase.DONE && batch.size() < nodes.size()) {
                resumeChecks();
            }
        }
    }

    private static final class Progress {
        final List<Target> targets;
        final Map<String, Long> results;
        final int total;
        int finished;
        int successful;
        long fastest;
        long published;

        Progress(List<Target> targets, int total) {
            this.targets = targets;
            this.total = total;
            results = cached(targets);
        }

        void add(Target target, long duration) {
            measured(target.key, duration);
            results.put(target.key, duration);
            finished++;
            if (duration > 0) {
                successful++;
                if (fastest == 0 || duration < fastest) {
                    fastest = duration;
                }
            }
        }

        Status status(Phase phase) {
            published = System.nanoTime();
            return snapshot(phase, targets, results, finished, total, successful, fastest);
        }
    }
}
