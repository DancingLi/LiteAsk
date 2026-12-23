package com.liteask.android;

public final class SelectionRulesTest {
    public static void main(String[] args) {
        keepsProcessTextSourceExact();
        keepsSendTextSourceExact();
        acceptsPlainTextMimeVariants();
        rejectsUnsupportedShare();
        handlesManualLaunchAndMissingExtras();
        rejectsBlankInput();
        countsUtf16AndRejectsOverLimit();
        System.out.println("SelectionRulesTest: PASS");
    }

    private static void keepsProcessTextSourceExact() {
        String source = "  if (a < b) {\r\n\treturn \"  值 \";  \n}\n";
        SelectionRules.Incoming incoming = SelectionRules.resolve(
                SelectionRules.ACTION_PROCESS_TEXT, "text/plain", source, "ignored");
        equal(Integer.valueOf(SelectionRules.SOURCE_PROCESS_TEXT), Integer.valueOf(incoming.source), "process source");
        equal(source, incoming.text, "process text");
        equal(null, incoming.problem, "process problem");
    }

    private static void keepsSendTextSourceExact() {
        String source = "\t第一行  \n   第二行\r\n\t\tcode();\n";
        SelectionRules.Incoming incoming = SelectionRules.resolve(
                SelectionRules.ACTION_SEND, "text/plain", "ignored", source);
        equal(Integer.valueOf(SelectionRules.SOURCE_SEND), Integer.valueOf(incoming.source), "send source");
        equal(source, incoming.text, "send text");
        equal(null, incoming.problem, "send problem");
    }

    private static void acceptsPlainTextMimeVariants() {
        check(SelectionRules.isPlainTextType("text/plain"), "exact mime");
        check(SelectionRules.isPlainTextType("Text/Plain; charset=UTF-8"), "mime with charset");
        check(SelectionRules.isPlainTextType(" text/plain ; charset=utf-8 "), "mime with spaced parameter");
        check(!SelectionRules.isPlainTextType("text/plainx"), "mime prefix is not plain text");
        check(!SelectionRules.isPlainTextType(null), "null mime");
    }

    private static void rejectsUnsupportedShare() {
        SelectionRules.Incoming incoming = SelectionRules.resolve(
                SelectionRules.ACTION_SEND, "image/png", "ignored", "not text");
        check(incoming.problem != null && incoming.problem.contains("纯文本"), "share rejection message");
        equal("", incoming.text, "rejected share has no source");
        equal(Integer.valueOf(SelectionRules.SOURCE_MANUAL), Integer.valueOf(incoming.source), "rejected source");
    }

    private static void handlesManualLaunchAndMissingExtras() {
        SelectionRules.Incoming manual = SelectionRules.resolve(
                "android.intent.action.MAIN", "text/plain", "ignored", "ignored");
        equal(Integer.valueOf(SelectionRules.SOURCE_MANUAL), Integer.valueOf(manual.source), "manual source");
        equal("", manual.text, "manual text");
        equal(null, manual.problem, "manual problem");

        SelectionRules.Incoming process = SelectionRules.resolve(
                SelectionRules.ACTION_PROCESS_TEXT, null, null, null);
        equal(Integer.valueOf(SelectionRules.SOURCE_PROCESS_TEXT), Integer.valueOf(process.source), "empty process source");
        equal("", process.text, "missing process extra");
        equal(null, process.problem, "empty process problem");

        SelectionRules.Incoming send = SelectionRules.resolve(
                SelectionRules.ACTION_SEND, "text/plain", null, null);
        equal(Integer.valueOf(SelectionRules.SOURCE_SEND), Integer.valueOf(send.source), "empty send source");
        equal("", send.text, "missing send extra");
        equal(null, send.problem, "empty send problem");
    }

    private static void rejectsBlankInput() {
        check(SelectionRules.inputProblem(null) != null, "null is blank");
        check(SelectionRules.inputProblem("") != null, "empty is blank");
        check(SelectionRules.inputProblem(" \t\r\n") != null, "ascii whitespace is blank");
        check(SelectionRules.inputProblem("\u00A0\u3000\n") != null, "unicode whitespace is blank");
        equal(null, SelectionRules.inputProblem(" \n代码\t "), "visible text with surrounding whitespace is valid");
    }

    private static void countsUtf16AndRejectsOverLimit() {
        equal(Integer.valueOf(16000), Integer.valueOf(SelectionRules.MAX_CHARS), "limit constant");
        equal(null, SelectionRules.inputProblem(repeat('a', 16000)), "exact max valid");
        String over = repeat('a', 16001);
        String problem = SelectionRules.inputProblem(over);
        check(problem != null, "16001 rejected");
        check(problem.contains("16001"), "problem includes actual count");
        check(problem.contains("16000"), "problem includes limit");
        check(problem.contains("不会截断"), "problem says no truncation");
        check(problem.contains("未发送"), "problem says not sent");
        check(SelectionRules.inputProblem(repeat('a', 15998) + "\uD83D\uDE00") == null, "surrogate pair fits 16000");
        check(SelectionRules.inputProblem(repeat('a', 15999) + "\uD83D\uDE00") != null, "surrogate pair counts as two");
        check(SelectionRules.inputProblem(repeat(' ', 16001)) != null, "overlong whitespace reports length");
    }

    private static String repeat(char value, int count) {
        char[] chars = new char[count];
        for (int index = 0; index < count; index++) {
            chars[index] = value;
        }
        return new String(chars);
    }

    private static void check(boolean condition, String label) {
        if (!condition) {
            throw new AssertionError(label);
        }
    }

    private static void equal(Object expected, Object actual, String label) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(label + ": expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
