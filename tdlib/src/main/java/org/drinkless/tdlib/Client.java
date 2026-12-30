// xArt Sh 1.11 — local replacement for TDLib's native `Client` dispatcher.
//
// This file is NOT TDLib and performs NO network communication. It keeps the
// public API surface that the unchanged Telegram X source compiles against and
// routes every request through a pluggable [Dispatcher] implemented by the Shad
// Adapter (app/src/main/java/org/thunderdog/challegram/shad/).
//
// Threading model (mirrors TDLib closely enough for Telegram X):
//   * One worker thread named "TDLib thread" executes every dispatched request
//     and every result/update callback, exactly like TDLib's own thread. This
//     is what Telegram X's `tdlib.ensureTdlibThread()` invariant expects.
//   * `send()` never blocks the caller: the request is queued and the
//     dispatcher may either answer synchronously (from the worker thread) or
//     complete later from any thread via the provided [Completion].
//   * Unhandled requests receive a `TdApi.Error` with code 501 — never a fake
//     success, never a simulated server response.
package org.drinkless.tdlib;

import androidx.annotation.Nullable;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public final class Client {

    /** Completion handle: lets a dispatcher answer asynchronously. */
    public interface Completion {
        void complete(TdApi.Object result);
    }

    /** Backend that answers TdApi requests. Implemented by the Shad Adapter. */
    public interface Dispatcher {
        /**
         * Handles a request queued on the TDLib thread.
         * @return a result to answer synchronously, or null if the dispatcher
         *         will call {@code completion.complete(...)} later (from any
         *         thread). Implementations MUST NOT synthesize fake successes.
         */
        @Nullable TdApi.Object dispatch(int accountId, TdApi.Function<?> query, Completion completion);

        /**
         * Handles a purely local utility request synchronously (called from
         * {@link #execute}). Must never block on network and must never
         * return null.
         */
        TdApi.Object dispatchSync(TdApi.Function<?> query);

        /** Called once per client when it is created; returns the account slot id. */
        int registerAccount();

        void unregisterAccount(int accountId);
    }

    public interface ResultHandler {
        void onResult(TdApi.Object object);
    }

    public interface ExceptionHandler {
        void onException(Throwable e);
    }

    public interface LogMessageHandler {
        void onLogMessage(int verbosityLevel, String message);
    }

    public interface Interceptor {
        TdApi.Object intercept(TdApi.Function<?> query);
    }

    public static class ExecutionException extends Exception {
        public final TdApi.Error error;

        ExecutionException(TdApi.Error error) {
            super(error.code + ": " + error.message);
            this.error = error;
        }
    }

    private static volatile Dispatcher dispatcher;
    private static volatile LogMessageHandler logMessageHandler;
    private static int logVerbosity = 0;

    private static final AtomicLong currentQueryId = new AtomicLong();
    private static final ConcurrentHashMap<Long, Handler> handlers = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Integer, ResultHandler> updateHandlers = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Integer, ExceptionHandler> defaultExceptionHandlers = new ConcurrentHashMap<>();
    private static final AtomicInteger clientCount = new AtomicInteger();

    // ---- the single "TDLib thread" ----------------------------------------

    private static final LinkedBlockingQueue<Runnable> QUEUE = new LinkedBlockingQueue<>();
    private static volatile Thread workerThread;
    private static volatile boolean workerStarted;

    private static synchronized void startWorkerIfNeeded() {
        if (workerStarted) {
            return;
        }
        workerStarted = true;
        Thread t = new Thread(() -> {
            while (true) {
                try {
                    Runnable r = QUEUE.take();
                    r.run();
                } catch (InterruptedException ignored) {
                    // keep serving; the process owns this thread for its lifetime
                } catch (Throwable ignored) {
                    // never let a handler kill the TDLib thread
                }
            }
        }, "TDLib thread");
        t.setDaemon(true);
        workerThread = t;
        t.start();
    }

    /** Runs {@code r} on the TDLib thread (queued; never inline if already there). */
    public static void runOnTdlibThread(Runnable r) {
        startWorkerIfNeeded();
        QUEUE.add(r);
    }

    public static boolean isTdlibThread() {
        Thread t = workerThread;
        return t != null && Thread.currentThread() == t;
    }

    private static final class Handler {
        final long queryId;
        final ResultHandler resultHandler;
        final ExceptionHandler exceptionHandler;
        final int accountId;

        Handler(long queryId, int accountId, ResultHandler resultHandler, ExceptionHandler exceptionHandler) {
            this.queryId = queryId;
            this.accountId = accountId;
            this.resultHandler = resultHandler;
            this.exceptionHandler = exceptionHandler;
        }
    }

    private final int accountId;
    private volatile Interceptor interceptor;

    /**
     * Installs the engine dispatcher. Called once by the Shad bridge during
     * application start-up. Passing null disconnects the dispatcher and makes
     * every request fail with 501 (no silent no-op success).
     */
    public static void setDispatcher(@Nullable Dispatcher dispatcher) {
        Client.dispatcher = dispatcher;
    }

    /** Delivers an engine-originated update to the UI layer (called by the bridge). */
    public static void deliverUpdate(int accountId, TdApi.Object update) {
        if (update == null) {
            return;
        }
        runOnTdlibThread(() -> {
            ResultHandler h = updateHandlers.get(accountId);
            if (h != null) {
                try {
                    h.onResult(update);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    public void send(TdApi.Function<?> query, @Nullable ResultHandler resultHandler, @Nullable ExceptionHandler exceptionHandler) {
        startWorkerIfNeeded();
        final long queryId = currentQueryId.incrementAndGet();
        final Handler handler = new Handler(queryId, accountId, resultHandler, exceptionHandler);
        if (resultHandler != null) {
            handlers.put(queryId, handler);
        }
        final Interceptor interceptor = this.interceptor;
        final int slot = this.accountId;
        Runnable task = () -> {
            TdApi.Object answer = null;
            if (interceptor != null) {
                answer = interceptor.intercept(query);
            }
            if (answer == null) {
                Dispatcher d = dispatcher;
                if (d == null) {
                    answer = unsupported(query, "Shad engine is not attached");
                } else {
                    try {
                        Completion completion = result -> complete(queryId, result);
                        answer = d.dispatch(slot, query, completion);
                    } catch (Throwable t) {
                        answer = new TdApi.Error(500, "Shad bridge failure: " + t.getMessage());
                    }
                }
            }
            if (answer != null) {
                complete(queryId, answer);
            }
        };
        if (isTdlibThread()) {
            // Avoid deep inline recursion: still queue it.
            QUEUE.add(task);
        } else {
            QUEUE.add(task);
        }
    }

    /** Completes a request from wherever it was produced; handler runs on TDLib thread. */
    private static void complete(long queryId, TdApi.Object result) {
        Runnable r = () -> {
            Handler handler = handlers.remove(queryId);
            if (handler == null || handler.resultHandler == null) {
                return;
            }
            try {
                handler.resultHandler.onResult(result);
            } catch (Throwable cause) {
                ExceptionHandler eh = handler.exceptionHandler != null
                    ? handler.exceptionHandler
                    : defaultExceptionHandlers.get(handler.accountId);
                if (eh != null) {
                    try {
                        eh.onException(cause);
                    } catch (Throwable ignored) {
                    }
                }
            }
        };
        if (isTdlibThread()) {
            r.run();
        } else {
            QUEUE.add(r);
        }
    }

    private static TdApi.Error unsupported(TdApi.Function<?> query, String reason) {
        String name = query != null ? query.getClass().getSimpleName() : "null";
        return new TdApi.Error(501, "Not supported by Shad engine: " + name + " (" + reason + ")");
    }

    public void send(TdApi.Function<?> query) {
        send(query, null, null);
    }

    public void send(TdApi.Function<?> query, ResultHandler resultHandler) {
        send(query, resultHandler, null);
    }

    public void setInterceptor(@Nullable Interceptor interceptor) {
        this.interceptor = interceptor;
    }

    /**
     * Synchronous local-only utility call (mime/extension mapping, markdown/text
     * entities, log levels...). Never touches the network.
     */
    @SuppressWarnings("unchecked")
    public static <T extends TdApi.Object> T execute(TdApi.Function<T> query) throws ExecutionException {
        Dispatcher d = dispatcher;
        TdApi.Object object;
        if (d == null) {
            // xArt Sh 1.11: a purely local logging/utility request must never
            // fail just because the engine dispatcher is not attached yet.
            // Telegram X's own `Settings` constructor calls these via
            // `Client.execute` and treats a failure as FATAL
            // (`Tracer.onTdlibFatalError` -> System.exit(1)), so answering a
            // local no-op here is what keeps start-up alive. Anything that is
            // *not* a local utility still gets an honest 501 below.
            object = localUtilityFallback(query);
            if (object == null) {
                object = unsupported(query, "Shad engine is not attached");
            }
        } else {
            try {
                object = d.dispatchSync(query);
            } catch (Throwable t) {
                object = new TdApi.Error(500, "Shad bridge failure: " + t.getMessage());
            }
        }
        if (object == null) {
            object = unsupported(query, "no synchronous handler");
        }
        if (object instanceof TdApi.Error) {
            throw new ExecutionException((TdApi.Error) object);
        }
        return (T) object;
    }

    /**
     * Answers the handful of requests that are pure local no-ops (TDLib's own
     * logger configuration) without a dispatcher. Returns null for everything
     * else — no Shad capability is ever faked here.
     */
    @Nullable
    private static TdApi.Object localUtilityFallback(TdApi.Function<?> query) {
        if (query == null) {
            return null;
        }
        if (query instanceof TdApi.SetLogStream
            || query instanceof TdApi.SetLogVerbosityLevel
            || query instanceof TdApi.SetLogTagVerbosityLevel
            || query instanceof TdApi.AddLogMessage) {
            return new TdApi.Ok();
        }
        if (query instanceof TdApi.GetLogTags) {
            TdApi.LogTags tags = new TdApi.LogTags();
            tags.tags = new String[0];
            return tags;
        }
        if (query instanceof TdApi.GetLogVerbosityLevel) {
            return new TdApi.LogVerbosityLevel(0);
        }
        if (query instanceof TdApi.GetLogTagVerbosityLevel) {
            return new TdApi.LogVerbosityLevel(0);
        }
        return null;
    }

    public static Client create(ResultHandler updateHandler, ExceptionHandler updateExceptionHandler, ExceptionHandler defaultExceptionHandler) {
        Client client = new Client();
        if (updateHandler != null) {
            updateHandlers.put(client.accountId, updateHandler);
        }
        if (defaultExceptionHandler != null) {
            defaultExceptionHandlers.put(client.accountId, defaultExceptionHandler);
        }
        return client;
    }

    public static void setLogMessageHandler(int maxVerbosityLevel, @Nullable LogMessageHandler logMessageHandler) {
        logVerbosity = maxVerbosityLevel;
        Client.logMessageHandler = logMessageHandler;
    }

    /** Forwards a log line to the installed handler (if any); never touches the network. */
    public static void log(int verbosityLevel, String message) {
        LogMessageHandler h = logMessageHandler;
        if (h != null && verbosityLevel <= logVerbosity) {
            h.onLogMessage(verbosityLevel, message);
        }
    }

    private Client() {
        clientCount.incrementAndGet();
        startWorkerIfNeeded();
        Dispatcher d = dispatcher;
        this.accountId = d != null ? d.registerAccount() : 0;
    }

    /** Releases the dispatcher registration for this client. */
    public void close() {
        Dispatcher d = dispatcher;
        if (d != null) {
            d.unregisterAccount(accountId);
        }
        updateHandlers.remove(accountId);
        defaultExceptionHandlers.remove(accountId);
        clientCount.decrementAndGet();
    }
}
