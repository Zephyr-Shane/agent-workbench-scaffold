package cn.szenith.ai.domain.platform.runtime;

import io.reactivex.rxjava3.core.Flowable;
import org.reactivestreams.Subscriber;
import org.reactivestreams.Subscription;

import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 把 {@link Flowable} 转成可阻塞迭代的事件流，并保持逐条背压。
 *
 * <p>不用 {@code blockingIterable()} 的原因：它在 {@code hasNext()} 里先检查错误再取队列，
 * 遇到「同步发完再报错」的上游（如预算超限）时会丢掉已经发出的事件。这里改为
 * 「先排空队列，再抛终止错误」，保证 {@code RunService} 能按顺序落库已产生的事件。</p>
 */
public final class BlockingEventStream implements Iterable<RuntimeEvent>, AutoCloseable {

    private static final Object COMPLETE = new Object();
    private static final Object CANCELLED = new Object();

    private final BlockingQueue<Object> queue = new LinkedBlockingQueue<>();
    private final AtomicReference<Throwable> error = new AtomicReference<>();
    private final AtomicReference<Subscription> subscription = new AtomicReference<>();

    private BlockingEventStream() {
    }

    /**
     * 订阅上游。上游同步发射时会先进入队列，由迭代器按需取出。
     */
    public static BlockingEventStream subscribe(Flowable<RuntimeEvent> source) {
        BlockingEventStream stream = new BlockingEventStream();
        source.subscribe(new Subscriber<RuntimeEvent>() {
            @Override
            public void onSubscribe(Subscription s) {
                stream.subscription.set(s);
                s.request(1);
            }

            @Override
            public void onNext(RuntimeEvent event) {
                stream.queue.offer(event);
            }

            @Override
            public void onError(Throwable t) {
                stream.error.set(t);
                stream.queue.offer(COMPLETE);
            }

            @Override
            public void onComplete() {
                stream.queue.offer(COMPLETE);
            }
        });
        return stream;
    }

    @Override
    public Iterator<RuntimeEvent> iterator() {
        return new Iterator<>() {
            private RuntimeEvent next;

            @Override
            public boolean hasNext() {
                if (next != null) {
                    return true;
                }
                Object item = poll();
                if (item == COMPLETE) {
                    Throwable t = error.get();
                    if (t != null) {
                        throw propagate(t);
                    }
                    return false;
                }
                if (item == CANCELLED) {
                    return false;
                }
                next = (RuntimeEvent) item;
                return true;
            }

            @Override
            public RuntimeEvent next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                RuntimeEvent value = next;
                next = null;
                return value;
            }

            /**
             * 队列空时补一次 request(1)，再阻塞等待；这样同步源与异步源都能工作，
             * 同时把内存占用限制在「一个事件」的量级。
             */
            private Object poll() {
                Object item = queue.poll();
                if (item != null) {
                    return item;
                }
                Subscription s = subscription.get();
                if (s != null) {
                    s.request(1);
                }
                try {
                    return queue.take();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("事件流被中断", e);
                }
            }
        };
    }

    /**
     * 提前终止上游（取消 / 预算超限）。
     */
    @Override
    public void close() {
        Subscription s = subscription.get();
        if (s != null) {
            s.cancel();
        }
        queue.offer(CANCELLED);
    }

    private static RuntimeException propagate(Throwable t) {
        if (t instanceof RuntimeException runtime) {
            return runtime;
        }
        return new IllegalStateException(t);
    }
}
