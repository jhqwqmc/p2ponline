package cn.gtemc.p2ponline.net;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

final class NodeChecks {
    private NodeChecks() {
    }

    // Quick checks sample the fastest nodes per transport and rotate in new candidates
    static List<Target> quick(NodeDirectory.Category kind, List<Target> targets, Set<String> before) {
        if (kind == NodeDirectory.Category.RELAY) return interleave(targets);
        boolean stun = kind == NodeDirectory.Category.STUN;
        Map<String, List<Target>> protocols = new LinkedHashMap<>();
        for (Target target : targets) {
            protocols.computeIfAbsent(target.protocol, k -> new ArrayList<>()).add(target);
        }
        List<Target> sample = new ArrayList<>();
        for (List<Target> group : protocols.values()) {
            int keep = Math.min(stun ? 3 : 1, group.size());
            sample.addAll(group.subList(0, keep));
            List<Target> alternatives = group.subList(keep, group.size());
            Collections.shuffle(alternatives);
            if (!before.isEmpty()) {
                alternatives.sort((a, b) -> Boolean.compare(before.contains(a.key), before.contains(b.key)));
            }
            sample.addAll(alternatives.subList(0, Math.min(stun ? 6 : 1, alternatives.size())));
        }
        return interleave(sample);
    }

    // Round-robin probes prevent large Nostr lists from delaying other transports
    static List<Target> interleave(List<Target> targets) {
        Map<String, Deque<Target>> groups = new LinkedHashMap<>();
        for (Target t : targets) {
            groups.computeIfAbsent(t.protocol, k -> new ArrayDeque<>()).add(t);
        }
        List<Target> result = new ArrayList<>(targets.size());
        while (!groups.isEmpty()) {
            Iterator<Deque<Target>> it = groups.values().iterator();
            while (it.hasNext()) {
                Deque<Target> group = it.next();
                result.add(group.remove());
                if (group.isEmpty()) {
                    it.remove();
                }
            }
        }
        return result;
    }

    static void run(List<Target> targets, int parallelism, BiConsumer<Target, Long> completed)
            throws InterruptedException {
        run(targets, parallelism, completed, () -> false);
    }

    static void run(List<Target> targets, int parallelism, BiConsumer<Target, Long> completed,
                    BooleanSupplier stop) throws InterruptedException {
        if (targets.isEmpty()) return;
        int limit = Math.min(parallelism, targets.size());
        ExecutorService pool = Executors.newFixedThreadPool(limit, task -> {
            Thread t = new Thread(task, "p2ponline-node-probe");
            t.setDaemon(true);
            return t;
        });
        try {
            CompletionService<Runnable> results = new ExecutorCompletionService<>(pool);
            int next = 0;
            for (int done = 0; done < targets.size(); done++) {
                while (next < targets.size() && next < done + limit && !stop.getAsBoolean()) {
                    if (Thread.currentThread().isInterrupted()) {
                        throw new InterruptedException();
                    }
                    Target target = targets.get(next++);
                    results.submit(() -> {
                        long duration = target.measure();
                        return () -> completed.accept(target, duration);
                    });
                }
                if (next == done) break;
                results.take().get().run();
            }
        } catch (ExecutionException unexpected) {
            throw new IllegalStateException("Probe worker failed", unexpected.getCause());
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(300, TimeUnit.MILLISECONDS);
        }
    }

    static final class Target {
        final String key;
        final String protocol;
        final String endpoint;
        final Callable<Boolean> probe;

        Target(String key, String protocol, String endpoint, Callable<Boolean> probe) {
            this.key = key;
            this.protocol = protocol;
            this.endpoint = endpoint;
            this.probe = probe;
        }

        long measure() {
            long started = System.nanoTime();
            try {
                return probe.call() ? NodeDirectory.elapsed(started) : -1L;
            } catch (Exception unreachable) {
                return -1L;
            }
        }
    }
}
