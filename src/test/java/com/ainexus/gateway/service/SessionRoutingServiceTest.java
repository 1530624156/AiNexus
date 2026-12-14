package com.ainexus.gateway.service;

import com.ainexus.gateway.redis.RedisSupport;
import com.ainexus.gateway.route.ChannelRoute;
import org.junit.jupiter.api.Test;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SessionRoutingServiceTest {
    private ChannelRoute route(long id) { var r = new ChannelRoute(); r.setId(id); r.setChannelModelId(id); return r; }

    @Test void absentSessionAndMissingIdentityPreserveLegacyOrder() {
        var redis = mock(RedisSupport.class);
        var svc = new SessionRoutingService(redis);
        var routes = List.of(route(1), route(2));
        assertSame(routes, svc.select("identity", "model", null, routes).candidates());
        assertSame(routes, svc.select(null, "model", "session", routes).candidates());
        verifyNoInteractions(redis);
    }

    @Test void redisBindingIsIsolatedAndFailoverUsesCompareAndSwap() {
        var redis = mock(RedisSupport.class);
        var client = mock(RedissonClient.class);
        var script = mock(RScript.class);
        var store = new ConcurrentHashMap<String,String>();
        when(client.getScript(any(org.redisson.client.codec.Codec.class))).thenReturn(script);
        when(redis.execute(any(), any())).thenAnswer(inv -> ((Function<RedissonClient, ?>) inv.getArgument(0)).apply(client));
        when(script.eval(any(), anyString(), any(), anyList(), any(Object[].class))).thenAnswer(inv -> {
            String lua = inv.getArgument(1);
            List<?> keys = inv.getArgument(3);
            Object[] args = java.util.Arrays.copyOfRange(inv.getArguments(), 4, inv.getArguments().length);
            String key = (String) keys.getFirst();
            synchronized (store) {
                String current = store.get(key);
                if (lua.contains("local v=")) {
                    if (current == null) store.put(key, (String) args[0]);
                    return store.get(key);
                }
                if (args[0].equals(current)) { store.put(key, (String) args[1]); return 1L; }
                return 0L;
            }
        });
        var a = new SessionRoutingService(redis);
        var b = new SessionRoutingService(redis);
        var one = route(1); var two = route(2); var three = route(3);
        var first = a.select("user", "model", "session", List.of(one, two, three));
        var concurrent = b.select("user", "model", "session", List.of(two, one, three));
        assertEquals(one, concurrent.candidates().getFirst());
        a.succeeded(first, two);
        b.succeeded(concurrent, three);
        assertEquals(two, b.select("user", "model", "session", List.of(one, two, three)).candidates().getFirst());
        assertEquals(one, a.select("other", "model", "session", List.of(one, two)).candidates().getFirst());
        assertEquals(one, a.select("user", "other", "session", List.of(one, two)).candidates().getFirst());
        var unavailable = a.select("user", "model", "session", List.of(three));
        assertEquals(three, unavailable.candidates().getFirst());
        assertEquals(two, a.select("user", "model", "session", List.of(one, two, three)).candidates().getFirst());
        a.succeeded(unavailable, three);
        assertEquals(three, a.select("user", "model", "session", List.of(one, two, three)).candidates().getFirst());
    }
}
