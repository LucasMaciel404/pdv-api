-- Mesma versão já aplicada, com conteúdo alterado: o checksum muda.
CREATE TABLE migration_probe (
    id   BIGSERIAL PRIMARY KEY,
    name VARCHAR(120) NOT NULL
);
