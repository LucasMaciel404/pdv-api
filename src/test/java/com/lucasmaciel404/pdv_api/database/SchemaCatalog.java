package com.lucasmaciel404.pdv_api.database;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Retrato do schema public lido do catálogo do PostgreSQL: colunas (tipo,
 * nulidade, default), ordem física das colunas, constraints com a definição
 * completa, índices e demais objetos. A tabela de histórico do Flyway fica de
 * fora, porque não faz parte do schema da aplicação.
 *
 * Dois bancos com o mesmo retrato têm o mesmo schema, sem depender da ordem
 * ou da formatação do texto de um dump.
 */
public final class SchemaCatalog {

    private static final String EXCLUDED_TABLE = "flyway_schema_history";

    private static final String[] QUERIES = {
            // Colunas
            """
            SELECT 'column|' || c.relname || '|' || a.attname || '|'
                   || format_type(a.atttypid, a.atttypmod) || '|'
                   || CASE WHEN a.attnotnull THEN 'NOT NULL' ELSE 'NULL' END || '|'
                   || coalesce(pg_get_expr(d.adbin, d.adrelid), '-')
            FROM pg_attribute a
            JOIN pg_class c ON c.oid = a.attrelid AND c.relkind = 'r'
            JOIN pg_namespace n ON n.oid = c.relnamespace AND n.nspname = 'public'
            LEFT JOIN pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum
            WHERE a.attnum > 0 AND NOT a.attisdropped AND c.relname <> '%1$s'
            ORDER BY c.relname, a.attname
            """,
            // Ordem física das colunas
            """
            SELECT 'column-order|' || c.relname || '|' || string_agg(a.attname, ',' ORDER BY a.attnum)
            FROM pg_attribute a
            JOIN pg_class c ON c.oid = a.attrelid AND c.relkind = 'r'
            JOIN pg_namespace n ON n.oid = c.relnamespace AND n.nspname = 'public'
            WHERE a.attnum > 0 AND NOT a.attisdropped AND c.relname <> '%1$s'
            GROUP BY c.relname
            ORDER BY c.relname
            """,
            // Constraints (PK, UNIQUE, FK, CHECK), com o nome e a definição
            """
            SELECT 'constraint|' || con.conrelid::regclass::text || '|' || con.conname || '|'
                   || con.contype::text || '|' || pg_get_constraintdef(con.oid)
            FROM pg_constraint con
            JOIN pg_class c ON c.oid = con.conrelid
            WHERE con.connamespace = 'public'::regnamespace AND c.relname <> '%1$s'
            ORDER BY 1
            """,
            // Índices
            """
            SELECT 'index|' || tablename || '|' || indexname || '|' || indexdef
            FROM pg_indexes
            WHERE schemaname = 'public' AND tablename <> '%1$s'
            ORDER BY 1
            """,
            // Outros objetos
            """
            SELECT 'object|' || kind || '|' || name FROM (
                SELECT 'sequence' AS kind, relname AS name FROM pg_class
                 WHERE relkind = 'S' AND relnamespace = 'public'::regnamespace
                UNION ALL SELECT 'view', relname FROM pg_class
                 WHERE relkind IN ('v', 'm') AND relnamespace = 'public'::regnamespace
                UNION ALL SELECT 'function', proname FROM pg_proc
                 WHERE pronamespace = 'public'::regnamespace
                UNION ALL SELECT 'trigger', tgname FROM pg_trigger t
                 JOIN pg_class c ON c.oid = t.tgrelid
                 WHERE NOT t.tgisinternal AND c.relnamespace = 'public'::regnamespace
                UNION ALL SELECT 'type', typname FROM pg_type
                 WHERE typnamespace = 'public'::regnamespace AND typtype IN ('e', 'd', 'c') AND typrelid = 0
                UNION ALL SELECT 'extension', extname FROM pg_extension WHERE extname <> 'plpgsql'
            ) objects
            ORDER BY 1
            """
    };

    private SchemaCatalog() {
    }

    public static List<String> snapshot(String jdbcUrl, String user, String password) throws SQLException {
        List<String> lines = new ArrayList<>();
        try (Connection connection = DriverManager.getConnection(jdbcUrl, user, password);
             Statement statement = connection.createStatement()) {
            for (String query : QUERIES) {
                try (ResultSet result = statement.executeQuery(query.formatted(EXCLUDED_TABLE))) {
                    while (result.next()) {
                        lines.add(result.getString(1));
                    }
                }
            }
        }
        return lines;
    }
}
