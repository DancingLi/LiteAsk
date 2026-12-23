package com.liteask.android;

public final class SelectionRequestGateTest {
    public static void main(String[] args) {
        duplicateStartDoesNotReplaceActiveToken();
        finishIsAcceptedOnlyOnce();
        cancelInvalidatesOldCallbacks();
        newRequestRejectsPreviousToken();
        zeroAndUnknownTokensAreInactive();
        System.out.println("SelectionRequestGateTest: PASS");
    }

    private static void duplicateStartDoesNotReplaceActiveToken() {
        SelectionRequestGate gate = new SelectionRequestGate();
        long first = gate.begin();
        check(first != 0L, "first token");
        check(gate.isBusy(), "busy after begin");
        equal(0L, gate.begin(), "duplicate begin");
        check(gate.isActive(first), "first stays active");
    }

    private static void finishIsAcceptedOnlyOnce() {
        SelectionRequestGate gate = new SelectionRequestGate();
        long token = gate.begin();
        check(gate.finish(token), "first finish");
        check(!gate.finish(token), "second finish");
        check(!gate.isBusy(), "idle after finish");
        check(!gate.isActive(token), "finished token inactive");
    }

    private static void cancelInvalidatesOldCallbacks() {
        SelectionRequestGate gate = new SelectionRequestGate();
        long token = gate.begin();
        equal(token, gate.cancel(), "cancel returns active token");
        equal(0L, gate.cancel(), "second cancel");
        check(!gate.isActive(token), "cancelled token inactive");
        check(!gate.isBusy(), "idle after cancel");
        check(!gate.finish(token), "late finish after cancel");
    }

    private static void newRequestRejectsPreviousToken() {
        SelectionRequestGate gate = new SelectionRequestGate();
        long first = gate.begin();
        gate.cancel();
        long second = gate.begin();
        check(second != 0L && second != first, "fresh token after cancel");
        check(!gate.finish(first), "old finish does not close new request");
        check(gate.isActive(second), "new request remains active");
        check(gate.finish(second), "new finish works");
        long third = gate.begin();
        check(third != first && third != second, "fresh token after finish");
    }

    private static void zeroAndUnknownTokensAreInactive() {
        SelectionRequestGate gate = new SelectionRequestGate();
        check(!gate.isActive(0L), "zero inactive before begin");
        long token = gate.begin();
        check(!gate.isActive(token + 99L), "unknown inactive");
        check(!gate.finish(0L), "zero cannot finish");
        check(!gate.finish(token + 99L), "unknown cannot finish");
        check(gate.isActive(token), "active survives wrong finishes");
    }

    private static void check(boolean condition, String label) {
        if (!condition) {
            throw new AssertionError(label);
        }
    }

    private static void equal(long expected, long actual, String label) {
        if (expected != actual) {
            throw new AssertionError(label + ": expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
