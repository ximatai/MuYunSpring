package net.ximatai.muyun.spring.platform.support;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.UUID;

/** Optional loopback-only scratch cluster for hosts with expensive Docker TCP forwarding. */
final class LocalPostgres {
    static TestDatabase.Server start(String bin) {
        try {
            Path root = Files.createTempDirectory("muyun-test-pg-");
            Path data = root.resolve("data");
            Path password = root.resolve("password");
            String secret = UUID.randomUUID().toString();
            String host = "127.0.0.1";
            int port;
            try (var socket = new ServerSocket(0, 1, InetAddress.getByName(host))) {
                port = socket.getLocalPort();
            }
            Runtime.getRuntime().addShutdownHook(new Thread(() -> cleanup(bin, root, data)));
            Files.writeString(password, secret);
            run(bin, "initdb", "-D", data.toString(), "-U", "test", "-A", "scram-sha-256",
                    "--pwfile=" + password, "--no-sync", "--locale=C", "-E", "UTF8");
            Files.delete(password);
            Files.writeString(data.resolve("postgresql.auto.conf"),
                    "listen_addresses = '127.0.0.1'\nunix_socket_directories = ''\nport = " + port + "\nfsync = off\n");
            run(bin, "pg_ctl", "-D", data.toString(), "-l", root.resolve("postgres.log").toString(), "-w", "start");
            return new TestDatabase.Server(host, port, "test", secret);
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot start isolated PostgreSQL", failure);
        }
    }

    private static void cleanup(String bin, Path root, Path data) {
        try {
            if (Files.exists(data.resolve("postmaster.pid"))) {
                run(bin, "pg_ctl", "-D", data.toString(), "-m", "fast", "-w", "stop");
            }
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        } catch (IOException failure) {
            failure.printStackTrace();
        }
    }

    private static void run(String bin, String program, String... args) throws IOException {
        var builder = new ProcessBuilder(Path.of(bin, program).toString());
        builder.command().addAll(java.util.List.of(args));
        builder.environment().keySet().removeIf(key -> key.startsWith("PG"));
        var process = builder.redirectErrorStream(true).start();
        try {
            byte[] output = process.getInputStream().readAllBytes();
            if (process.waitFor() != 0) throw new IOException(program + " failed: " + new String(output));
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IOException(failure);
        }
    }
}
