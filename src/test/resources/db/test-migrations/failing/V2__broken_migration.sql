-- A primeira instrução é válida; a segunda falha. No PostgreSQL a migração
-- inteira roda numa transação, então a tabela parcial não pode sobrar.
CREATE TABLE partial_table (id BIGINT PRIMARY KEY);
ALTER TABLE table_that_does_not_exist ADD COLUMN x INT;
