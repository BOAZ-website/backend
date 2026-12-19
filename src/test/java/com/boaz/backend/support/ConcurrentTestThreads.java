package com.boaz.backend.support;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 동시성 테스트가 만든 스레드 풀과 멈춤 래치를 모아 두었다가, 테스트가 끝나면 다음 테스트 전에 모두 정리한다.
 *
 * <p>동시성 테스트는 요청 하나를 잠금을 쥔 채 래치에서 멈춰 둔다. 테스트가 중간에 실패하면 멈춘 스레드가 트랜잭션과
 * 행 잠금을 쥔 채 남고, {@code shutdownNow()}는 스레드가 끝나기를 기다리지 않는다. 그러면 정리 SQL이나 다음 테스트가
 * 그 잠금을 기다리거나, 다음 테스트의 잠금 대기 확인이 남은 트랜잭션을 자기 요청으로 오인한다.
 * {@link #close()}는 래치를 모두 풀고 풀을 닫은 뒤 스레드가 끝날 때까지 기다린다. 테스트 클래스의
 * {@code @AfterEach}에서 행을 지우기 전에 부른다.
 */
public final class ConcurrentTestThreads implements AutoCloseable {

    private static final long TERMINATION_TIMEOUT_SECONDS = 30;

    private final List<ExecutorService> pools = new ArrayList<>();
    private final List<CountDownLatch> gates = new ArrayList<>();
    private final List<Runnable> releases = new ArrayList<>();

    /** 정리 대상으로 등록한 스레드 풀. */
    public synchronized ExecutorService pool(int threads) {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        pools.add(pool);
        return pool;
    }

    /** 멈춘 요청을 이어 가게 하는 래치(카운트 1). 테스트가 풀지 못하고 끝나도 {@link #close()}가 푼다. */
    public synchronized CountDownLatch gate() {
        CountDownLatch gate = new CountDownLatch(1);
        gates.add(gate);
        return gate;
    }

    /** {@link #close()}가 풀을 닫기 전에 부를 일. 예: 기다리는 스레드를 깨우는 {@code CyclicBarrier.reset()}. */
    public synchronized void onClose(Runnable release) {
        releases.add(release);
    }

    @Override
    public synchronized void close() throws InterruptedException {
        gates.forEach(CountDownLatch::countDown);
        releases.forEach(Runnable::run);
        pools.forEach(ExecutorService::shutdownNow);
        for (ExecutorService pool : pools) {
            if (!pool.awaitTermination(TERMINATION_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("동시성 테스트 스레드가 " + TERMINATION_TIMEOUT_SECONDS + "초 안에 끝나지 않았다");
            }
        }
        pools.clear();
        gates.clear();
        releases.clear();
    }
}
