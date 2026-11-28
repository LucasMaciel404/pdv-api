package com.lucasmaciel404.pdv_api.database;

/**
 * Imagem do PostgreSQL usada pelo Testcontainers.
 *
 * Fixada em 16.15 (Debian 16.15-1.pgdg13+2), a mesma build do PostgreSQL
 * local via Docker, para que os testes e o schema exportado reflitam o
 * ambiente de desenvolvimento.
 */
public final class TestPostgres {

    public static final String IMAGE = "postgres:16.15";

    public static final String EXPECTED_VERSION = "PostgreSQL 16.15";

    private TestPostgres() {
    }
}
