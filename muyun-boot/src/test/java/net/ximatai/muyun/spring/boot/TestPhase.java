package net.ximatai.muyun.spring.boot;

/** Inclusive wall time. No test parameters, SQL or tenant data are logged. */
record TestPhase(String name, long started) implements AutoCloseable {
    static TestPhase start(String name) {
        return new TestPhase(name, System.nanoTime());
    }

    @Override public void close() {
        System.out.println("[phase] " + name + " " + (System.nanoTime() - started));
    }
}
