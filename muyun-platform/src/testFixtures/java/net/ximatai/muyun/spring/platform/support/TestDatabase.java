package net.ximatai.muyun.spring.platform.support;

import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.lifecycle.Startable;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;

/** One server per Gradle worker. @Container owns only the database, never the shared server. */
public final class TestDatabase implements Startable {
    private static class Worker {
        static final Server SERVER = startServer();

        private static Server startServer() {
            String bin = System.getenv("MUYUN_TEST_PG_BIN");
            if (bin != null && !bin.isBlank()) return LocalPostgres.start(bin);
            var container = new PostgreSQLContainer<>("postgres:16-alpine");
            container.start();
            Runtime.getRuntime().addShutdownHook(new Thread(container::stop));
            return new Server(container.getHost(), container.getMappedPort(5432),
                    container.getUsername(), container.getPassword());
        }
    }

    record Server(String host, int port, String username, String password) {
        String url(String database) {
            return "jdbc:postgresql://" + host + ":" + port + "/" + database;
        }

        void execute(String sql) {
            try (var connection = DriverManager.getConnection(url("postgres"), username, password);
                 var statement = connection.createStatement()) {
                statement.execute(sql);
            } catch (SQLException failure) {
                throw new IllegalStateException(sql, failure);
            }
        }
    }

    private String database;

    @Override
    public synchronized void start() {
        if (database != null) return;
        long started = System.nanoTime();
        String name = "it_" + UUID.randomUUID().toString().replace("-", "");
        Worker.SERVER.execute("CREATE DATABASE " + name + " TEMPLATE template0");
        database = name;
        System.out.println("[phase] database.start " + (System.nanoTime() - started));
    }

    @Override
    public synchronized void stop() {
        if (database == null) return;
        Worker.SERVER.execute("DROP DATABASE " + database + " WITH (FORCE)");
        database = null;
    }

    public synchronized String getJdbcUrl() {
        if (database == null) throw new IllegalStateException("Database not started");
        return Worker.SERVER.url(database);
    }

    public String getUsername() { return Worker.SERVER.username(); }
    public String getPassword() { return Worker.SERVER.password(); }
    public String getDriverClassName() { return "org.postgresql.Driver"; }
    public String getHost() { return Worker.SERVER.host(); }
    public int getMappedPort(int port) {
        if (port != 5432) throw new IllegalArgumentException("Unexpected port " + port);
        return Worker.SERVER.port();
    }
}
