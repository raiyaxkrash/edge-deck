package com.digma.edgedeck.core;

import com.digma.edgedeck.SafetyManager;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Lightweight thread-safe event bus for EDGE CORE modules (zero Android dependencies).
 */
public final class EdgeEventBus {
    public enum Type {
        ADAPTER_SELECTED,
        TELEMETRY_UPDATED,
        SAFETY_CHANGED,
        HAL_WRITE_VERIFIED,
        HAL_WRITE_FAILED,
        STOCK_RESTORED,
        PROFILE_APPLIED
    }

    public static final class Event {
        public final long tsMs;
        public final Type type;
        public final String source;
        public final String detail;

        public Event(long tsMs, Type type, String source, String detail) {
            this.tsMs = tsMs;
            this.type = type;
            this.source = source != null ? source : "";
            this.detail = detail != null ? detail : "";
        }

        public String toJson() {
            return "{\"ts\":" + tsMs
                    + ",\"type\":" + SafetyManager.jsonQuote(type.name())
                    + ",\"source\":" + SafetyManager.jsonQuote(source)
                    + ",\"detail\":" + SafetyManager.jsonQuote(detail)
                    + "}";
        }
    }

    public interface Listener {
        void onEvent(Event event);
    }

    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final List<Event> history = new ArrayList<>();
    private static final int MAX_HISTORY = 50;

    public void subscribe(Listener listener) {
        if (listener != null) listeners.add(listener);
    }

    public void unsubscribe(Listener listener) {
        if (listener != null) listeners.remove(listener);
    }

    public void publish(Type type, String source, String detail) {
        Event ev = new Event(System.currentTimeMillis(), type, source, detail);
        synchronized (history) {
            history.add(ev);
            while (history.size() > MAX_HISTORY) history.remove(0);
        }
        for (Listener l : listeners) {
            try { l.onEvent(ev); } catch (Throwable ignored) {}
        }
    }

    public List<Event> recentEvents() {
        synchronized (history) {
            return Collections.unmodifiableList(new ArrayList<>(history));
        }
    }
}
