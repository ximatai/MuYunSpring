package net.ximatai.muyun.spring.platform.support;

import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class TestDatabaseIT {
    @Test
    void isolatesConcurrentDatabasesAndRecreatesAnEmptyDatabaseAfterStop() throws SQLException {
        try (var first = new TestDatabase(); var second = new TestDatabase()) {
            first.start();
            second.start();
            String original = first.getJdbcUrl();
            first.start();
            assertThat(first.getJdbcUrl()).isEqualTo(original);
            assertThat(second.getJdbcUrl()).isNotEqualTo(original);
            assertThat(second.getMappedPort(5432)).isEqualTo(first.getMappedPort(5432));
            try (var a = connect(first); var b = connect(second);
                 var sql = a.createStatement(); var other = b.createStatement()) {
                sql.execute("create table marker (id int)");
                other.execute("create table marker (id int)");
                first.stop();
                assertThat(a.isValid(1)).isFalse();
                assertThat(b.isValid(1)).isTrue();
                assertThatThrownBy(first::getJdbcUrl).isInstanceOf(IllegalStateException.class);
                try (var check = b.prepareStatement("select count(*) from pg_database where datname = ?")) {
                    check.setString(1, original.substring(original.lastIndexOf('/') + 1));
                    try (var rows = check.executeQuery()) {
                        assertThat(rows.next()).isTrue();
                        assertThat(rows.getInt(1)).isZero();
                    }
                }
            }
            first.start();
            try (var fresh = connect(first); var sql = fresh.createStatement()) {
                sql.execute("create table marker (id int)");
            }
        }
    }

    private Connection connect(TestDatabase db) throws SQLException {
        return DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword());
    }
}
