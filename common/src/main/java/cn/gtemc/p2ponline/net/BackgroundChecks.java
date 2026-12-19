package cn.gtemc.p2ponline.net;

import cn.gtemc.p2ponline.net.NodeChecks.Target;

import java.util.*;

final class BackgroundChecks {
    private final List<Target> targets;
    private final List<String> keys = new ArrayList<>();
    private final Deque<Target> queue = new ArrayDeque<>();
    private final Map<String, Long> results;
    private final boolean needed;

    BackgroundChecks(List<Target> ordered, NodeTimings live, NodeTimings pending) {
        this.targets = ordered;
        for (Target target : ordered) {
            keys.add(target.key);
        }
        // Live measurements take precedence over unfinished background checks
        results = pending.snapshot(keys);
        results.putAll(live.snapshot(keys));
        List<Target> remainder = new ArrayList<>();
        boolean resume = false;
        for (Target target : ordered) {
            if (live.attempted(target.key)) continue;
            if (pending.attempted(target.key)) {
                // The game may have exited during the final save
                resume = true;
                continue;
            }
            remainder.add(target);
        }
        queue.addAll(NodeChecks.interleave(remainder));
        needed = resume || !queue.isEmpty();
    }

    boolean needed() {
        return needed;
    }

    boolean finished() {
        return queue.isEmpty();
    }

    Target next(NodeTimings live) {
        while (!queue.isEmpty()) {
            Target target = queue.remove();
            if (!live.attempted(target.key)) return target;
            results.putAll(live.snapshot(Collections.singletonList(target.key)));
        }
        return null;
    }

    void record(NodeTimings pending, Target target, long millis) {
        pending.measured(target.key, millis);
        results.put(target.key, millis);
    }

    NodeDirectory.Status status() {
        return NodeDirectory.snapshot(NodeDirectory.Phase.IDLE, targets, results,
                targets.size() - queue.size(), targets.size(), 0, 0, true);
    }

    List<String> completedKeys() {
        if (!finished()) throw new IllegalStateException("Incomplete node checks");
        return Collections.unmodifiableList(keys);
    }
}
