package org.mifos.identityaccountmapper.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * PHEE-506: V4 on a database that already has a duplicate payee fails as a whole (no constraint left behind),
 * and goes through once the duplicate is removed and Flyway is repaired, as its header says.
 */
@Testcontainers(disabledWithoutDocker = true)
class UniqueIdentityMigrationTest {

    private static final String ROOT = "root";

    @Test
    void aDuplicateStopsTheMigrationCleanlyAndTheRetryWorksAfterCleanUp() throws SQLException {
        String url = MySqlTestDatabase.urlFor("unique_identity");
        flyway(url, "3").migrate();
        try (Connection connection = DriverManager.getConnection(url, ROOT, MySqlTestDatabase.ROOT_PASSWORD);
                Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO identity_details (master_id, created_on, registering_institution_id, payee_identity)"
                    + " VALUES ('m1', NOW(), 'tenant-a', 'payee'), ('m2', NOW(), 'tenant-a', 'payee'), ('m3', NOW(), 'tenant-b', 'payee')");
        }

        assertThatThrownBy(() -> flyway(url, "latest").migrate()).isInstanceOf(FlywayException.class);
        assertThat(uniqueIndexes(url)).isZero();

        try (Connection connection = DriverManager.getConnection(url, ROOT, MySqlTestDatabase.ROOT_PASSWORD);
                Statement statement = connection.createStatement()) {
            statement.executeUpdate("DELETE FROM identity_details WHERE master_id = 'm2'");
        }
        flyway(url, "latest").repair();
        flyway(url, "latest").migrate();

        assertThat(uniqueIndexes(url)).isEqualTo(2);
    }

    private static Flyway flyway(String url, String target) {
        return Flyway.configure().dataSource(url, ROOT, MySqlTestDatabase.ROOT_PASSWORD).target(target).load();
    }

    private static int uniqueIndexes(String url) throws SQLException {
        try (Connection connection = DriverManager.getConnection(url, ROOT, MySqlTestDatabase.ROOT_PASSWORD);
                Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics"
                        + " WHERE table_schema = DATABASE() AND table_name = 'identity_details' AND index_name LIKE 'uq_identity_%'")) {
            rows.next();
            return rows.getInt(1);
        }
    }
}
