package com.campuscompute.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Ensures PostgreSQL enum CHECK constraints stay in sync when new Java enum constants
 * (e.g., UserType.FACULTY) are added, because Hibernate ddl-auto=update does not
 * automatically alter existing CHECK constraints on PostgreSQL.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class SchemaConstraintInitializer {

    private final DataSource dataSource;

    @EventListener(ApplicationReadyEvent.class)
    public void syncEnumCheckConstraints() {
        try (Connection conn = dataSource.getConnection()) {
            String product = conn.getMetaData().getDatabaseProductName();
            if (product == null || !product.toLowerCase().contains("postgres")) {
                return;
            }

            List<String> constraintsToDrop = new ArrayList<>();
            String lookupSql = "SELECT conname FROM pg_constraint " +
                    "WHERE conrelid = 'users'::regclass AND contype = 'c' " +
                    "AND (pg_get_constraintdef(oid) ILIKE '%user_type%' OR pg_get_constraintdef(oid) ILIKE '%role%')";
            try (PreparedStatement ps = conn.prepareStatement(lookupSql);
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    constraintsToDrop.add(rs.getString("conname"));
                }
            }

            try (Statement st = conn.createStatement()) {
                for (String name : constraintsToDrop) {
                    String safeName = name.replaceAll("[^a-zA-Z0-9_]", "");
                    if (!safeName.isEmpty()) {
                        st.execute("ALTER TABLE users DROP CONSTRAINT IF EXISTS \"" + safeName + "\"");
                    }
                }
                st.execute("ALTER TABLE users DROP CONSTRAINT IF EXISTS users_user_type_check");
                st.execute("ALTER TABLE users ADD CONSTRAINT users_user_type_check " +
                        "CHECK (user_type IN ('STUDENT', 'FACULTY', 'ORG_ADMIN'))");
                st.execute("ALTER TABLE users DROP CONSTRAINT IF EXISTS users_role_check");
                st.execute("ALTER TABLE users ADD CONSTRAINT users_role_check " +
                        "CHECK (role IN ('STUDENT', 'FACULTY', 'ADMIN', 'ORG_ADMIN', 'ROOT'))");
            }
            log.info("Synchronized PostgreSQL enum CHECK constraints on table 'users'");
        } catch (Exception e) {
            log.warn("Could not synchronize enum CHECK constraints: {}", e.getMessage());
        }
    }
}
