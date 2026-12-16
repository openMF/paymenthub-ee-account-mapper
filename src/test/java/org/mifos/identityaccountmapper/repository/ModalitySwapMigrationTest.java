package org.mifos.identityaccountmapper.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;

/** PHEE-482: V5 swaps the stored codes 02 and 04, so each row keeps its meaning under the spec's codes. */
@Testcontainers(disabledWithoutDocker = true)
class ModalitySwapMigrationTest {

    private static final String ROOT = "root";

    @Test
    void storedVouchersAndProxiesKeepTheirMeaningAndOtherCodesAreUnchanged() throws SQLException {
        String url = MySqlTestDatabase.urlFor("modality_swap");
        migrate(url, "4");
        try (Connection connection = DriverManager.getConnection(url, ROOT, MySqlTestDatabase.ROOT_PASSWORD);
                Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO payment_modality_details (master_id, modality) VALUES"
                    + " ('m-00', '00'), ('m-01', '01'), ('m-02', '02'), ('m-03', '03'), ('m-04', '04'), ('m-null', NULL)");
            statement.executeUpdate("INSERT INTO error_tracking (request_id, payee_identity, modality, error_description) VALUES"
                    + " ('r', 'p-02', '02', 'e'), ('r', 'p-04', '04', 'e'), ('r', 'p-99', '99', 'e')");
        }

        migrate(url, "latest");

        try (Connection connection = DriverManager.getConnection(url, ROOT, MySqlTestDatabase.ROOT_PASSWORD);
                Statement statement = connection.createStatement()) {
            assertThat(modalities(statement, "SELECT master_id, modality FROM payment_modality_details"))
                    .containsExactlyInAnyOrderEntriesOf(
                            Map.of("m-00", "00", "m-01", "01", "m-02", "04", "m-03", "03", "m-04", "02", "m-null", "<null>"));
            assertThat(modalities(statement, "SELECT payee_identity, modality FROM error_tracking"))
                    .containsExactlyInAnyOrderEntriesOf(Map.of("p-02", "04", "p-04", "02", "p-99", "99"));
        }
    }

    private static void migrate(String url, String target) {
        Flyway.configure().dataSource(url, ROOT, MySqlTestDatabase.ROOT_PASSWORD).target(target).load().migrate();
    }

    private static Map<String, String> modalities(Statement statement, String query) throws SQLException {
        Map<String, String> byKey = new LinkedHashMap<>();
        try (ResultSet rows = statement.executeQuery(query)) {
            while (rows.next()) {
                String modality = rows.getString(2);
                byKey.put(rows.getString(1), modality == null ? "<null>" : modality);
            }
        }
        return byKey;
    }
}
