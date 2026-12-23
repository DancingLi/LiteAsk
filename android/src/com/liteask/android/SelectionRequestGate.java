package com.liteask.android;

public final class SelectionRequestGate {
    private long serial;
    private long active;
    private boolean busy;

    public synchronized long begin() {
        if (busy) {
            return 0L;
        }
        busy = true;
        active = ++serial;
        return active;
    }

    public synchronized boolean isActive(long token) {
        return busy && token != 0L && token == active;
    }

    public synchronized boolean finish(long token) {
        if (!isActive(token)) {
            return false;
        }
        busy = false;
        active = 0L;
        return true;
    }

    public synchronized long cancel() {
        if (!busy) {
            return 0L;
        }
        long previous = active;
        busy = false;
        active = 0L;
        return previous;
    }

    public synchronized boolean isBusy() {
        return busy;
    }
}
