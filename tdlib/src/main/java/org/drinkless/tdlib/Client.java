// xArt Sh 1.11 — local replacement for TDLib's native `Client` dispatcher.
//
// This file is NOT TDLib and performs NO network communication. It keeps the
// public API surface that the unchanged Telegram X UI source compiles against
// and routes every request through a pluggable [Dispatcher] so that the Shad
// engine (see the future `shad-td-bridge` module) can answer the small subset
// of requests that has a real Shad equivalent.
//
// Unhandled requests receive a `TdApi.Error` with code 501 — never a fake
// success, never a simulated server response.
package org.drinkless.tdlib;

import androidx.annotation.Nullable;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public final class Client {

    /** Backend that answers TdApi requests. Implemented by the Shad bridge. */
    public interface Dispatcher {
        /**
         * Handles a request. Must call either {@code resultHandler.onResult(...)} or
         * {@code updatesHandler.onUpdate(...)} eventually. Returning a non-null object
         * answers synchronously. Returning null means "handled asynchronously".
         * Implementations MUST NOT synthesize fake successful responses.
         */
        @Nullable TdApi.Object dispatch(int accountId, TdApi.Function<?> query);

        /** Called once per client when it is created; returns the account slot id. */
        int registerAccount();

        void unregisterAccount(int accountId);
    }

    /** Receives asynchronous TdApi updates (never raw Telegram updates here). */
    public interface UpdatesReceiver {
        void onUpdate(int accountId, TdApi.Object update);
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
    private static volatile UpdatesReceiver updatesReceiver;
    private static volatile LogMessageHandler logMessageHandler;
    private static int logVerbosity = 0;

    private static final AtomicLong currentQueryId = new AtomicLong();
    private static final ConcurrentHashMap<Long, Handler> handlers = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Integer, ResultHandler> updateHandlers = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Integer, ExceptionHandler> defaultExceptionHandlers = new ConcurrentHashMap<>();
    private static final AtomicInteger clientCount = new AtomicInteger();

    private static final class Handler {
        final ResultHandler resultHandler;
        final ExceptionHandler exceptionHandler;

        Handler(ResultHandler resultHandler, ExceptionHandler exceptionHandler) {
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

    public static void setUpdatesReceiver(@Nullable UpdatesReceiver receiver) {
        Client.updatesReceiver = receiver;
    }

    /** Delivers an engine-originated update to the UI layer (called by the bridge). */
    public static void deliverUpdate(int accountId, TdApi.Object update) {
        if (update == null) {
            return;
        }
        UpdatesReceiver receiver = updatesReceiver;
        if (receiver != null) {
            receiver.onUpdate(accountId, update);
        }
    }

    public void send(TdApi.Function<?> query, @Nullable ResultHandler resultHandler, @Nullable ExceptionHandler exceptionHandler) {
        TdApi.Object answer = null;
        Interceptor interceptor = this.interceptor;
        if (interceptor != null) {
            answer = interceptor.intercept(query);
        }
        if (answer == null) {
            Dispatcher d = dispatcher;
            if (d == null) {
                answer = unsupported(query, "Shad engine is not attached");
            } else {
                try {
                    answer = d.dispatch(accountId, query);
                } catch (Throwable t) {
                    answer = new TdApi.Error(500, "Shad bridge failure: " + t.getMessage());
                }
            }
        }
        if (answer != null) {
            long queryId = currentQueryId.incrementAndGet();
            if (resultHandler != null) {
                handlers.put(queryId, new Handler(resultHandler, exceptionHandler));
                finish(queryId, answer);
            }
        }
    }

    private void finish(long queryId, TdApi.Object object) {
        Handler handler = handlers.remove(queryId);
        if (handler == null) {
            return;
        }
        try {
            handler.resultHandler.onResult(object);
        } catch (Throwable cause) {
            ExceptionHandler eh = handler.exceptionHandler != null
                ? handler.exceptionHandler
                : defaultExceptionHandlers.get(accountId);
            if (eh != null) {
                try {
                    eh.onException(cause);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static TdApi.Error unsupported(TdApi.Function<?> query, String reason) {
        String name = query != null ? query.getClass().getSimpleName() : "null";
        return new TdApi.Error(501, "Not supported by Shad engine: " + name + " (" + reason + ")");
    }

    public void send(TdApi.Function<?> query, ResultHandler resultHandler) {
        send(query, resultHandler, null);
    }

    public void setInterceptor(@Nullable Interceptor interceptor) {
        this.interceptor = interceptor;
    }

    @SuppressWarnings("unchecked")
    public static <T extends TdApi.Object> T execute(TdApi.Function<T> query) throws ExecutionException {
        Dispatcher d = dispatcher;
        TdApi.Object object = d != null
            ? d.dispatch(0, query)
            : unsupported(query, "Shad engine is not attached");
        if (object == null) {
            object = unsupported(query, "no synchronous handler");
        }
        if (object instanceof TdApi.Error) {
            throw new ExecutionException((TdApi.Error) object);
        }
        return (T) object;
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
