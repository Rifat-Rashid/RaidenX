package com.genius.raidenx;

import static org.junit.Assert.*;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class StagePreloaderTest {
    @Test public void consumesPreparedDataOnceAndCanBypassAnUnrelatedJob() throws Exception {
        CountDownLatch started = new CountDownLatch(1), finish = new CountDownLatch(1);
        AtomicInteger releases = new AtomicInteger();
        try (StagePreloader<Integer> cache = new StagePreloader<>("test", n -> releases.incrementAndGet())) {
            Thread owner = Thread.currentThread();
            cache.prepare("one", () -> {
                assertNotSame(owner, Thread.currentThread());
                started.countDown();
                assertTrue(finish.await(5, TimeUnit.SECONDS));
                return 1;
            });
            assertTrue(started.await(5, TimeUnit.SECONDS));
            cache.prepare("one", () -> 99);
            cache.prepare("two", () -> 2);
            assertEquals(2, (int) cache.take("two"));
            finish.countDown();
            assertEquals(1, (int) cache.take("one"));
            assertNull(cache.take("one"));
        } finally {
            finish.countDown();
        }
        assertEquals(0, releases.get());
    }

    @Test public void evictionAndCloseReleaseRunningAndCompletedJobsExactlyOnce() throws Exception {
        CountDownLatch started = new CountDownLatch(1), finish = new CountDownLatch(1);
        CountDownLatch released = new CountDownLatch(2);
        AtomicInteger total = new AtomicInteger();
        try (StagePreloader<Integer> cache = new StagePreloader<>("test", n -> {
            total.addAndGet(n);
            released.countDown();
        })) {
            cache.prepare("one", () -> 1);
            cache.prepare("two", () -> {
                started.countDown();
                finish.await(5, TimeUnit.SECONDS);
                return 2;
            });
            assertTrue(started.await(5, TimeUnit.SECONDS));
            cache.prepare("three", () -> 4);
            assertNull(cache.take("one"));
            assertEquals(1, total.get());
        } finally {
            finish.countDown();
        }
        assertTrue(released.await(5, TimeUnit.SECONDS));
        assertEquals(3, total.get());
    }
}
