package cn.gtemc.p2ponline.buildlogic;

import java.io.FilterReader;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;

public final class WebSocketSource extends FilterReader {
    public WebSocketSource(Reader source) throws IOException {
        super(withoutLegacyMethods(source));
    }

    private static String readSource(Reader input) throws IOException {
        var buffer = new StringWriter();
        try (input) {
            input.transferTo(buffer);
        }
        return buffer.toString();
    }

    private static Reader withoutLegacyMethods(Reader input) throws IOException {
        String text = readSource(input);
        // Only the excluded Android SNI helper needs these reflection methods
        int start = text.indexOf("    public static Constructor<?> getConstructor(");
        if (start < 0
                || text.indexOf("public static Object newInstance(", start) < 0
                || text.indexOf("public static Method getMethod(", start) < 0
                || text.indexOf("public static Object invoke(", start) < 0) {
            throw new IOException("Review upstream Misc.java before changing the WebSocket dependency");
        }

        return new StringReader(text.substring(0, start).stripTrailing()
                .replace("import java.lang.reflect.Constructor;", "")
                .replace("import java.lang.reflect.Method;", "") + "\n}\n");
    }

    public static final class ReadingThread extends FilterReader {
        public ReadingThread(Reader source) throws IOException {
            super(fixCloseTimer(readSource(source).replace("\r\n", "\n")));
        }

        private static Reader fixCloseTimer(String text) throws IOException {
            // A late requestStop can schedule another timer after the reader has shut down
            text = replaceOnce(text, "    private Timer mCloseTimer;",
                    "    // P2P Online: protect the reader's final cancellation with mCloseLock.\n"
                            + "    private boolean mReaderFinished;\n"
                            + "    private Timer mCloseTimer;");

            // The finally block cancels the timer even if frame handling throws
            text = replaceOnce(text,
                    "\n        // Cancel a task which calls Socket.close() if running.\n"
                            + "        cancelClose();\n",
                    "");
            String errorHandler = "            manager.callOnUnexpectedError(cause);\n"
                    + "        }";
            text = replaceOnce(text, errorHandler,
                    errorHandler + "\n        finally\n"
                            + "        {\n"
                            + "            cancelClose();\n"
                            + "        }");

            String locked = "        synchronized (mCloseLock)\n        {\n";
            String schedule = "            cancelCloseTask();\n"
                    + "            scheduleCloseTask();";
            String cancel = "            cancelCloseTask();\n"
                    + "        }";
            text = replaceOnce(text, locked + schedule,
                    locked + "            if (mReaderFinished) return;\n" + schedule);
            text = replaceOnce(text, locked + cancel,
                    locked + "            mReaderFinished = true;\n" + cancel);
            text = replaceOnce(text, "new Timer(\"ReadingThreadCloseTimer\")",
                    "new Timer(\"ReadingThreadCloseTimer\", true)");
            return new StringReader(text);
        }

        private static String replaceOnce(String text, String before, String after) throws IOException {
            int start = text.indexOf(before);
            if (start < 0 || start != text.lastIndexOf(before)) {
                throw new IOException("Review upstream ReadingThread.java before changing the WebSocket dependency");
            }
            return text.replace(before, after);
        }
    }
}
