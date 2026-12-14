package com.ainexus.gateway.service;

import com.ainexus.gateway.redis.RedisSupport;
import com.ainexus.gateway.route.ChannelRoute;
import org.redisson.api.RScript;
import org.redisson.client.codec.StringCodec;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/** Distributed, expiring bindings for explicit authenticated conversation sessions. */
@Service
public class SessionRoutingService {
    public static final String HEADER = "X-AiNexus-Session-Id";
    private static final long TTL_SECONDS = 86400;
    private static final String CLAIM = "local v=redis.call('get',KEYS[1]); "
            + "if v then redis.call('expire',KEYS[1],ARGV[2]); return v end; "
            + "redis.call('set',KEYS[1],ARGV[1],'EX',ARGV[2]); return ARGV[1]";
    private static final String REPLACE = "if redis.call('get',KEYS[1])==ARGV[1] then "
            + "redis.call('set',KEYS[1],ARGV[2],'EX',ARGV[3]); return 1 end; return 0";
    private final RedisSupport redis;

    public SessionRoutingService(RedisSupport redis) { this.redis = redis; }

    /** Null identity, absent/blank session, or unavailable Redis deliberately preserves legacy routing. */
    public Binding select(String identity, String model, String session, List<ChannelRoute> candidates) {
        if (identity == null || session == null || session.isBlank()) return new Binding(null, null, candidates);
        if (session.length() > 256) throw com.ainexus.gateway.common.BizException.badRequest("invalid_session_id", "Session ID exceeds 256 characters");
        String key = "ainexus:session-route:" + hash(identity.length() + ":" + identity + model.length() + ":" + model + session.length() + ":" + session);
        List<Object> args = new ArrayList<>();
        args.add(routeId(candidates.getFirst()));
        args.add(Long.toString(TTL_SECONDS));
        String chosen = redis.execute(client -> client.getScript(StringCodec.INSTANCE).eval(RScript.Mode.READ_WRITE,
                CLAIM, RScript.ReturnType.VALUE, List.of(key), args.toArray()), null);
        if (chosen == null) return new Binding(null, null, candidates);
        List<ChannelRoute> ordered = new ArrayList<>(candidates.size());
        candidates.stream().filter(r -> routeId(r).equals(chosen)).findFirst().ifPresent(ordered::add);
        // A temporarily unavailable binding remains the CAS expectation; only a successful
        // alternative replaces it. This also prevents stale snapshots from clobbering it.
        if (ordered.isEmpty()) return new Binding(key, chosen, candidates);
        candidates.stream().filter(r -> r != ordered.getFirst()).forEach(ordered::add);
        return new Binding(key, chosen, ordered);
    }

    /** CAS prevents an older in-flight request from overwriting a newer failover. */
    public void succeeded(Binding binding, ChannelRoute route) {
        if (binding == null || binding.key() == null || routeId(route).equals(binding.selected())) return;
        redis.execute(client -> client.getScript(StringCodec.INSTANCE).eval(RScript.Mode.READ_WRITE, REPLACE,
                RScript.ReturnType.INTEGER, List.of(binding.key()), binding.selected(), routeId(route), Long.toString(TTL_SECONDS)), null);
    }

    static String routeId(ChannelRoute route) { return route.getId() + ":" + route.getChannelModelId(); }
    public static String hash(String input) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    public record Binding(String key, String selected, List<ChannelRoute> candidates) { }
}
