package finalassignmentbackend.testutil;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.regex.*;

/** Dedicated-server fixture. Never runs the shared script's USE/DROP/data statements. */
public class HardeningTestResource implements QuarkusTestResourceLifecycleManager {
    private String baseUrl;
    private String user;
    private String password;
    private String database;
    public static volatile String jdbcUrl;

    @Override public Map<String,String> start() {
        baseUrl = required("QUARKUS_HARDENING_MYSQL_URL");
        if (!baseUrl.matches("jdbc:mysql://(127\\.0\\.0\\.1|localhost):13316/")) {
            throw new IllegalStateException("Hardening tests require the dedicated localhost:13316 server with no database in its URL");
        }
        user = required("QUARKUS_HARDENING_MYSQL_USER");
        password = required("QUARKUS_HARDENING_MYSQL_PASSWORD");
        database = "quarkus_hardening_test_" + UUID.randomUUID().toString().replace("-", "");
        jdbcUrl = baseUrl + database + "?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC";
        try (Connection admin = DriverManager.getConnection(baseUrl + "?allowPublicKeyRetrieval=true&useSSL=false", user, password);
             Statement statement = admin.createStatement()) {
            statement.execute("CREATE DATABASE " + identifier(database) + " CHARACTER SET utf8mb4");
        } catch (SQLException e) { throw new IllegalStateException("Cannot create isolated hardening database", e); }
        try (Connection connection = connection(); Statement statement = connection.createStatement()) {
            Path root = repositoryRoot();
            String script = Files.readString(root.resolve("database/traffic.sql"));
            Matcher tables = Pattern.compile("(?ms)^CREATE TABLE `([a-z_]+)` \\(.*?^\\)\\s*ENGINE[^;]*;").matcher(script);
            statement.execute("SET FOREIGN_KEY_CHECKS=0");
            int count = 0;
            while (tables.find()) { statement.execute(tables.group()); count++; }
            if (count < 15) throw new IllegalStateException("Shared schema extraction did not find the expected tables");
            statement.execute("SET FOREIGN_KEY_CHECKS=1");
            // Pre-existing account-link/version migration intent, with unsigned IDs
            // matching the original schema. No legacy script or production data is altered.
            addColumn(connection, "driver_information", "auth_user_id", "BIGINT UNSIGNED NULL");
            for (String table : List.of("vehicle_information", "fine_record", "payment_record", "appeal_record", "deduction_record")) {
                addColumn(connection, table, "driver_id", "BIGINT UNSIGNED NULL");
            }
            addColumn(connection, "payment_record", "version", "INT NOT NULL DEFAULT 0");
            statement.execute("ALTER TABLE sys_request_history MODIFY request_method VARCHAR(20) NOT NULL DEFAULT 'UNKNOWN', MODIFY request_url VARCHAR(500) NOT NULL DEFAULT '', MODIFY business_type VARCHAR(50) NOT NULL DEFAULT 'GENERAL'");
            statement.execute("CREATE TABLE quarkus_tx_probe (id INT PRIMARY KEY, value_text VARCHAR(100)) ENGINE=InnoDB");
            Path ledgerMigration = root.resolve("database/migrations/quarkus/000001_ledger_claims.up.sql");
            if (Files.exists(ledgerMigration)) executeSimpleMigration(connection, ledgerMigration);
            Path paymentMigration = root.resolve("database/migrations/quarkus/000002_payment_workflow_status.up.sql");
            if (Files.exists(paymentMigration)) executeSimpleMigration(connection, paymentMigration);
            Path appealMigration=root.resolve("database/migrations/quarkus/000004_appeal_edit_version.up.sql");
            if(Files.exists(appealMigration))executeSimpleMigration(connection,appealMigration);
            // Shared published 500-character contract; no existing business database is migrated here.
            executeSimpleMigration(connection,root.resolve("final_assignment_backend_go/database/migrations/000006_appeal_reason_capacity.up.sql"));
            executeSimpleMigration(connection, root.resolve("finalAssignmentBackend/src/main/resources/rag/rag_schema.sql"));
            executeSimpleMigration(connection, root.resolve("final_assignment_backend_go/database/migrations/000005_rag_processing_lease.up.sql"));
        } catch (Exception e) { stop(); throw new IllegalStateException("Cannot prepare isolated hardening schema", e); }
        return Map.of("quarkus.datasource.jdbc.url", jdbcUrl, "quarkus.datasource.username", user, "quarkus.datasource.password", password,
                "elasticsearch.host", System.getenv().getOrDefault("QUARKUS_HARDENING_ES_URL","http://127.0.0.1:19210"), "rag.index.name", database + "_index", "rag.index.alias", database + "_alias");
    }

    public static Connection connection() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, required("QUARKUS_HARDENING_MYSQL_USER"), required("QUARKUS_HARDENING_MYSQL_PASSWORD"));
    }
    public static void executeDelimitedMigration(Connection connection,Path file)throws Exception {
        String delimiter=";";StringBuilder sql=new StringBuilder();
        try(Statement statement=connection.createStatement()) {
            for(String line:Files.readAllLines(file)) {
                if(line.stripLeading().startsWith("--")||line.isBlank())continue;
                if(line.stripLeading().startsWith("DELIMITER ")){delimiter=line.trim().substring(10).trim();continue;}
                sql.append(line).append('\n');
                if(line.stripTrailing().endsWith(delimiter)) {
                    String command=sql.toString().stripTrailing();
                    statement.execute(command.substring(0,command.length()-delimiter.length()));sql.setLength(0);
                }
            }
            if(!sql.toString().isBlank())throw new IllegalStateException("Unterminated migration statement");
        }
    }
    public static Path repositoryRoot() {
        for (Path path = Path.of("").toAbsolutePath(); path != null; path = path.getParent()) {
            if (Files.isRegularFile(path.resolve("database/traffic.sql"))) return path;
        }
        throw new IllegalStateException("Cannot locate repository schema");
    }
    public static void executeSimpleMigration(Connection connection, Path path) throws Exception {
        String sql = Files.readString(path).replaceAll("(?m)^\\s*--.*$", "");
        try (Statement statement = connection.createStatement()) {
            for (String part : sql.split(";")) if (!part.isBlank()) statement.execute(part.trim());
        }
    }
    private static void addColumn(Connection connection, String table, String column, String ddl) throws SQLException {
        try (PreparedStatement check = connection.prepareStatement("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name=? AND column_name=?")) {
            check.setString(1, table); check.setString(2, column);
            try (ResultSet result = check.executeQuery()) {
                result.next(); if (result.getInt(1) != 0) return;
            }
        }
        try (Statement statement = connection.createStatement()) { statement.execute("ALTER TABLE " + table + " ADD COLUMN " + column + " " + ddl); }
    }
    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException("Set " + name + " for dedicated hardening integration tests");
        return value;
    }
    private static String identifier(String name) {
        if (!name.matches("quarkus_hardening_test_[a-f0-9]{32}")) throw new IllegalArgumentException("Refusing unsafe test database name");
        return "`" + name + "`";
    }
    @Override public void stop() {
        if (database == null) return;
        try (Connection admin = DriverManager.getConnection(baseUrl + "?allowPublicKeyRetrieval=true&useSSL=false", user, password);
             Statement statement = admin.createStatement()) { statement.execute("DROP DATABASE " + identifier(database)); }
        catch (SQLException e) { throw new IllegalStateException("Cannot remove dedicated test database", e); }
        finally { database = null; }
    }
}
