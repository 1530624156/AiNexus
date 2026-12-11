package com.ainexus.gateway.service;

import com.ainexus.gateway.common.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;
import java.util.HashMap;
import java.util.Map;
import okhttp3.Call;

/** Dynamic global gateway concurrency limit with bounded waiting admission. */
@Service
@RequiredArgsConstructor
public class GatewayConcurrencyService {

    private final GatewayRuntimeSettingsService settingsService;
    private final Object monitor = new Object();
    private int active;
    private int waiting;
    private final Map<Thread, RequestState> requests = new HashMap<>();

    public Permit acquire() {
        return acquire(TimeUnit.SECONDS.toMillis(settingsService.get().queueTimeoutSeconds()));
    }

    Permit acquire(long maxWaitMs) {
        synchronized (monitor) {
            RequestState state = new RequestState(Thread.currentThread());
            requests.put(state.thread, state);
            try {
            GatewayRuntimeSettingsService.Settings settings = settingsService.get();
            if (settings.maxConcurrent() == 0) { active++; return new Permit(state); }
            if (active >= settings.maxConcurrent()) {
                if (settings.queueCapacity() == 0 || waiting >= settings.queueCapacity()) {
                    throw BizException.rateLimited("Gateway concurrency limit reached and waiting queue is full");
                }
                waiting++;
                long deadline = System.currentTimeMillis() + maxWaitMs;
                try {
                    while (settingsService.get().maxConcurrent() != 0 && active >= settingsService.get().maxConcurrent()) {
                        checkCancelled(state);
                        long remaining = deadline - System.currentTimeMillis();
                        if (remaining <= 0) {
                            throw BizException.rateLimited(
                                    "Gateway concurrency queue timed out after " + maxWaitMs + "ms");
                        }
                        monitor.wait(remaining);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw BizException.rateLimited("Gateway request interrupted while waiting for concurrency permit");
                } finally { waiting--; }
            }
            checkCancelled(state);
            active++;
            return new Permit(state);
            } catch (RuntimeException e) {
                requests.remove(state.thread, state);
                throw e;
            }
        }
    }

    public int cancelAll() {
        synchronized (monitor) {
            int count = 0;
            for (RequestState state : requests.values()) {
                if (state.cancelled) continue;
                state.cancelled = true;
                count++;
                if (state.call != null) state.call.cancel();
                state.thread.interrupt();
            }
            monitor.notifyAll();
            return count;
        }
    }

    public void checkCancelled() {
        synchronized (monitor) { checkCancelled(requests.get(Thread.currentThread())); }
    }

    public void registerCall(Call call) {
        synchronized (monitor) {
            RequestState state = requests.get(Thread.currentThread());
            checkCancelled(state);
            if (state != null) state.call = call;
        }
    }

    private void checkCancelled(RequestState state) {
        if (state != null && state.cancelled) throw BizException.rateLimited("Gateway request cancelled by administrator");
    }

    private static final class RequestState {
        final Thread thread;
        boolean cancelled;
        Call call;
        RequestState(Thread thread) { this.thread = thread; }
    }

    public Snapshot snapshot() { synchronized (monitor) { return new Snapshot(active, waiting, settingsService.get().maxConcurrent(), settingsService.get().queueCapacity()); } }

    public record Snapshot(int active, int waiting, int maxConcurrent, int queueCapacity) { }

    public final class Permit implements AutoCloseable {
        private final RequestState state;
        private Permit(RequestState state) { this.state = state; }
        private boolean released;
        @Override public void close() {
            synchronized (monitor) {
                if (!released) { released = true; requests.remove(state.thread, state); active--; monitor.notifyAll(); }
            }
        }
    }
}
