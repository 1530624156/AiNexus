package com.ainexus.gateway.annual;

import com.ainexus.gateway.redis.RedisSupport;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import lombok.RequiredArgsConstructor;
import org.redisson.client.codec.StringCodec;
import org.springframework.stereotype.Component;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Stream;

@Component
@RequiredArgsConstructor
class ReportCache {
    private static final String PREFIX = "ainexus:annual-report:2026:";
    private final RedisSupport redis;
    private final ObjectMapper codec = new ObjectMapper().registerModule(new JavaTimeModule());
    private final ConcurrentHashMap<String, Entry> local = new ConcurrentHashMap<>();
    private final Object[] locks = Stream.generate(Object::new).limit(64).toArray();
    private final Object rankLock = new Object();
    private record Entry(Object value, long expires) {}

    AnnualReport user(long id, Supplier<AnnualReport> load) {
        synchronized (locks[Math.floorMod(id, locks.length)]) {
            return cached(PREFIX + "v2:user:" + id, Duration.ofMinutes(10), AnnualReport.class, load);
        }
    }

    Ranks ranks(Supplier<Ranks> load) {
        synchronized (rankLock) {
            return cached(PREFIX + "global-ranks", Duration.ofMinutes(30), Ranks.class, load);
        }
    }

    private <T> T cached(String key, Duration ttl, Class<T> type, Supplier<T> load) {
        Entry hit = local.get(key);
        if (hit != null && System.nanoTime() - hit.expires < 0) return type.cast(hit.value);
        String json = redis.execute(c -> c.<String>getBucket(key, StringCodec.INSTANCE).get(), null);
        if (json != null) {
            try {
                T value = codec.readValue(json, type);
                if (value != null) return value;
            } catch (JsonProcessingException ignored) { /* Rebuild incompatible cached data. */ }
        }
        T value = load.get();
        Boolean stored = redis.execute(c -> {
            try {
                c.<String>getBucket(key, StringCodec.INSTANCE).set(codec.writeValueAsString(value), ttl);
                return true;
            } catch (JsonProcessingException ignored) {
                return false;
            }
        }, false);
        if (!Boolean.TRUE.equals(stored)) {
            synchronized (local) {
                long now = System.nanoTime();
                if (local.size() >= 256) local.values().removeIf(e -> now - e.expires >= 0);
                if (local.size() >= 256) local.remove(local.keys().nextElement());
                local.put(key, new Entry(value, now + ttl.toNanos()));
            }
        }
        return value;
    }
}
