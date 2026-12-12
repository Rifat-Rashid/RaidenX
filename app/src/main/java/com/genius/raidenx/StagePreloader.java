package com.genius.raidenx;

import java.util.LinkedHashMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Two upcoming pages or tracks. Only CPU work runs here, never GL or playback. */
final class StagePreloader<T> implements AutoCloseable {
    private final ThreadPoolExecutor worker;
    private final LinkedHashMap<String, Job> jobs = new LinkedHashMap<>();
    private final Consumer<T> release;

    StagePreloader(String name, Consumer<T> release) {
        this.release = release;
        worker = new ThreadPoolExecutor(0, 1, 5, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), task -> {
            Thread thread = new Thread(task, name);
            thread.setPriority(Thread.MIN_PRIORITY);
            return thread;
        });
    }

    synchronized void prepare(String key, Callable<T> load) {
        if (worker.isShutdown() || jobs.containsKey(key)) return;
        if (jobs.size() == 2) discard(jobs.keySet().iterator().next());
        Job job = new Job(load);
        jobs.put(key, job);
        worker.execute(job);
    }

    T take(String key) {
        Job job;
        synchronized (this) { job = jobs.remove(key); }
        if (job == null) return null;
        // A direct checkpoint can beat the worker. Claim that job immediately instead
        // of waiting behind unrelated work or decoding the same asset twice.
        if (worker.remove(job)) job.run();
        try {
            return job.get();
        } catch (InterruptedException e) {
            job.discard();
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted loading " + key, e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Failed loading " + key, e.getCause());
        }
    }

    private void discard(String key) {
        Job job = jobs.remove(key);
        if (!worker.remove(job)) job.discard();
    }

    synchronized void clear() {
        while (!jobs.isEmpty()) discard(jobs.keySet().iterator().next());
    }

    @Override public synchronized void close() {
        clear();
        worker.shutdown();
    }

    private final class Job extends FutureTask<T> {
        private boolean discarded;

        Job(Callable<T> task) { super(task); }

        synchronized void discard() {
            if (isDone()) releaseResult();
            else discarded = true;
        }

        @Override protected synchronized void done() {
            if (discarded) releaseResult();
        }

        private void releaseResult() {
            try {
                release.accept(get());
            } catch (ExecutionException ignored) {
                // No resource was created.
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
