package com.brewflock.platformservice.chat.internal;

import com.brewflock.platformservice.chat.internal.assignment.Dispatcher;
import com.brewflock.platformservice.chat.internal.assignment.OfferExpiry;
import com.brewflock.platformservice.chat.internal.assignment.PresenceSweeper;
import com.brewflock.platformservice.chat.internal.events.OutboxRelay;
import com.brewflock.platformservice.chat.internal.events.RealtimeConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Chat's background loops, one virtual thread each. Every instance runs them: they find their work in
 * chat_pending_work, keep nothing in memory and are kept apart by row locks.
 */
@Component
public class ChatWorkers implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(ChatWorkers.class);

    private record Loop(String name, Duration interval, Runnable tick) {
    }

    private final List<Loop> loops;
    private final boolean enabled;
    private final List<Thread> threads = new ArrayList<>();
    private CountDownLatch stopping = new CountDownLatch(1);

    ChatWorkers(Dispatcher dispatcher, OfferExpiry expiry, PresenceSweeper sweeper, OutboxRelay relay,
                RealtimeConsumer realtime,
                @Value("${app.chat.workers-enabled:true}") boolean enabled) {
        this.loops = List.of(new Loop("chat-dispatcher", Duration.ofMillis(500), dispatcher::tick),
                new Loop("chat-offer-expiry", Duration.ofSeconds(1), expiry::tick),
                new Loop("chat-presence", Duration.ofSeconds(5), sweeper::tick),
                new Loop("chat-outbox-relay", Duration.ofMillis(500), relay::tick),
                // Its fetch waits up to a second itself
                new Loop("chat-realtime", Duration.ofMillis(100), realtime::tick));
        this.enabled = enabled;
    }

    // A runtime switch: a @ConditionalOnProperty would be fixed when the native image is built
    @Override
    public synchronized void start() {
        if (enabled && threads.isEmpty()) {
            var stop = new CountDownLatch(1);
            stopping = stop;
            loops.forEach(loop -> threads.add(Thread.ofVirtual().name(loop.name()).start(() -> run(loop, stop))));
        }
    }

    // No interrupt: in a virtual thread it would close the socket of a query under way
    @Override
    public synchronized void stop() {
        stopping.countDown();
        for (Thread thread : threads) {
            try {
                thread.join(Duration.ofSeconds(10));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        threads.clear();
    }

    @Override
    public synchronized boolean isRunning() {
        return !threads.isEmpty();
    }

    // Sleeps between ticks until told to stop
    private void run(Loop loop, CountDownLatch stop) {
        try {
            do {
                try {
                    loop.tick().run();
                } catch (RuntimeException e) {
                    LOG.error("{} failed", loop.name(), e);
                }
            } while (!stop.await(loop.interval().toMillis(), TimeUnit.MILLISECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
