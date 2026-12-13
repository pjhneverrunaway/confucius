package com.pjh.confucius.test;

import java.sql.Connection;
import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;

/**
 * Applies the same db/changelog/db.changelog-master.yaml used by the
 * dev/ops `liquibase` docker-compose service (docker-compose.yml) to an
 * ephemeral Testcontainers Postgres instance, so integration tests see
 * the real schema rather than inventing a second, parallel way to set
 * one up (003-unread-tracking — no existing Testcontainers-Postgres
 * test precedent in this project).
 */
public final class LiquibaseSchema {

    private LiquibaseSchema() {
    }

    public static void apply(Connection connection) throws Exception {
        Database database =
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection));
        try (Liquibase liquibase = new Liquibase(
                "db/changelog/db.changelog-master.yaml", new ClassLoaderResourceAccessor(), database)) {
            liquibase.update();
        }
    }
}
