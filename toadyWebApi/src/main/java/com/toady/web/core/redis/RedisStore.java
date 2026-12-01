package com.toady.web.core.redis;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Function;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Redis 연결. 호스트가 비어 있으면 꺼진 상태로, 모든 호출이 빈 결과를 돌려 호출하는 쪽이 메모리로 처리한다.
 * Redis가 응답하지 않으면 사이트를 막지 않도록 짧은 시간 안에 포기하고 30초 동안 Redis를 건너뛴다(차단기).
 * 다시 붙으면 자동으로 Redis를 쓴다. 그 사이 메모리에 쌓인 기록은 합치지 않는다(요청 제한이 잠깐 느슨해질 뿐).
 * 스프링의 RedisTemplate 대신 Lettuce 클라이언트를 직접 쓴다. SlidingWindows(요청 제한·로그인 실패)와
 * SharedCache(외부 API 결과 캐시)가 이 클래스를 통해서만 Redis에 접근한다.
 */
// @Slf4j: log 필드 생성
@Slf4j
// @Component: 빈 하나로 등록되어 앱 전체가 연결 하나를 함께 쓴다
@Component
public class RedisStore {
    static final Duration COMMAND_TIMEOUT = Duration.ofMillis(300);
    static final Duration PAUSE_AFTER_FAILURE = Duration.ofSeconds(30);
    /** 키 앞에 붙여 다른 용도와 섞이지 않게 한다. */
    public static final String PREFIX = "toady:";

    private final RedisClient client;
    // volatile: 여러 요청 스레드가 읽고 쓰므로, 한 스레드가 바꾼 값을 다른 스레드가 바로 보게 한다
    private volatile StatefulRedisConnection<String, String> connection;
    private volatile long pausedUntil;
    private volatile boolean downLogged;

    /** 설정 값(REDIS_HOST 등)으로 클라이언트만 만든다. 실제 연결은 첫 명령 때 connect()에서 한다. */
    // @Autowired: 이 생성자로 빈을 만들라는 표시. @Value로 toady.redis.* 설정 값을 받는다(콜론 뒤는 기본값)
    @Autowired
    public RedisStore(
            @Value("${toady.redis.host:}") String host,
            @Value("${toady.redis.port:6379}") int port,
            @Value("${toady.redis.password:}") String password) {
        if (host == null || host.isBlank()) {
            client = null;
            log.info("Redis is not configured (REDIS_HOST empty); rate limits and caches stay in memory");
            return;
        }
        RedisURI.Builder uri =
                RedisURI.builder().withHost(host.trim()).withPort(port).withTimeout(COMMAND_TIMEOUT);
        if (password != null && !password.isBlank()) uri.withPassword(password.toCharArray());
        client = RedisClient.create(uri.build());
        client.setOptions(io.lettuce.core.ClientOptions.builder()
                .socketOptions(io.lettuce.core.SocketOptions.builder()
                        .connectTimeout(Duration.ofSeconds(1))
                        .build())
                // 끊긴 동안 명령을 쌓아 두지 않는다(쌓이면 다시 붙을 때 오래된 요청 제한 기록이 한꺼번에 들어간다).
                .disconnectedBehavior(io.lettuce.core.ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .build());
    }

    /** 테스트용: Redis 없이 메모리로만 동작한다. */
    public static RedisStore disabled() {
        return new RedisStore("", 6379, "");
    }

    /** REDIS_HOST가 설정돼 있는지(지금 연결되는지와는 별개). */
    public boolean configured() {
        return client != null;
    }

    /** 상태 확인용: OFF(설정 없음) · UP · DOWN. */
    public String status() {
        if (client == null) return "OFF";
        return call(commands -> commands.ping()).filter("PONG"::equals).isPresent() ? "UP" : "DOWN";
    }

    /**
     * Redis 명령을 실행한다. 꺼져 있거나 실패하면 빈 값을 돌려주고, 호출한 쪽은 메모리 동작으로 대신한다.
     * 결과가 null인 명령(없는 키 GET 등)도 빈 값이므로, 실패와 구분이 필요하면 {@link #available()}로 먼저 확인한다.
     */
    public <T> Optional<T> call(Function<RedisCommands<String, String>, T> command) {
        if (!available()) return Optional.empty();
        try {
            T result = command.apply(connect().sync());
            if (downLogged) {
                downLogged = false;
                log.info("Redis is reachable again");
            }
            return Optional.ofNullable(result);
        } catch (RuntimeException failure) {
            pausedUntil = System.currentTimeMillis() + PAUSE_AFTER_FAILURE.toMillis();
            if (!downLogged) {
                downLogged = true;
                log.warn(
                        "Redis call failed; using in-memory fallback for {}s: {}",
                        PAUSE_AFTER_FAILURE.toSeconds(),
                        failure.getClass().getSimpleName());
            }
            return Optional.empty();
        }
    }

    /** 설정돼 있고 최근 실패로 쉬는 중이 아닌지. */
    public boolean available() {
        return client != null && System.currentTimeMillis() >= pausedUntil;
    }

    /**
     * 처음 한 번만 연결하고, 끊긴 뒤의 재연결은 Lettuce에 맡긴다(끊긴 동안 명령은 REJECT_COMMANDS로 바로 실패한다).
     * 연결 시도는 잠금 안에서 하나만 하고, 실패하면 잠금을 놓기 전에 쉬는 시간을 기록한다. 기다리던 요청 스레드는
     * 잠금을 얻은 뒤 쉬는 중임을 보고 바로 메모리로 넘어간다(Redis 장애 때 요청마다 1초씩 줄 서지 않게).
     */
    private StatefulRedisConnection<String, String> connect() {
        var current = connection;
        if (current != null) return current;
        synchronized (this) {
            if (connection != null) return connection;
            if (!available()) throw new IllegalStateException("Redis is paused after a recent failure");
            try {
                var opened = client.connect();
                opened.setTimeout(COMMAND_TIMEOUT);
                connection = opened;
                return opened;
            } catch (RuntimeException failure) {
                pausedUntil = System.currentTimeMillis() + PAUSE_AFTER_FAILURE.toMillis();
                throw failure;
            }
        }
    }

    /** 앱 종료 때 연결과 클라이언트 스레드를 정리한다. */
    // @PreDestroy: 스프링이 빈을 없애기 직전(앱 종료 시) 한 번 부른다
    @PreDestroy
    public void close() {
        if (connection != null) connection.close();
        if (client != null) client.shutdown(Duration.ZERO, Duration.ofSeconds(2));
    }
}
