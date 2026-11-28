# Banco de dados: migrações e baseline

## Situação atual

- O schema de produção foi criado pelo Hibernate (`spring.jpa.hibernate.ddl-auto=update`).
  Não existe histórico de migrações.
- O Flyway está instalado, mas **desligado por padrão** (`FLYWAY_ENABLED=false`).
- `src/main/resources/db/migration/` está vazio de propósito: nenhuma migração
  será escrita antes de existir uma baseline obtida do banco real.

> Não ligue `FLYWAY_ENABLED` em produção agora. Com o schema existente e sem a
> tabela `flyway_schema_history`, o Flyway recusa migrar e a aplicação não sobe.
> `baseline-on-migrate` fica `false` para que um schema desconhecido nunca seja
> marcado como versionado automaticamente.

## Estratégia de baseline

1. **Obter o schema real de produção** (somente estrutura, sem dados). Veja o
   passo a passo abaixo.
2. **Comparar** esse schema com o que as entidades geram. O teste
   `PdvApiApplicationTests` grava o schema gerado pelas entidades em
   `target/schema-snapshots/entities-schema.sql`.
3. **Escrever `V1__baseline.sql`** reproduzindo exatamente o schema de produção,
   e não o das entidades. As diferenças viram migrações `V2+`, revisadas uma a uma.
4. **Validar num banco descartável**: aplicar a V1 num PostgreSQL limpo e comparar
   o resultado com o dump de produção (`pg_dump --schema-only` dos dois deve ser
   equivalente).
5. **Registrar a baseline em produção**, com backup antes, usando
   `flyway baseline -baselineVersion=1` (marca a V1 como já aplicada, sem executá-la).
6. Só então ligar `FLYWAY_ENABLED=true` e, depois de estabilizar, trocar
   `ddl-auto=update` por `validate`.

Os passos 5 e 6 alteram produção e exigem aprovação explícita.

## Como gerar o dump de produção

Precisa do cliente `pg_dump` **da mesma versão principal do servidor ou mais nova**.
Para descobrir a versão do servidor:

```sql
SELECT version();
```

### Opção A: `pg_dump` instalado localmente

Use a *External Database URL* do PostgreSQL no painel do Render
(`postgresql://USUARIO:SENHA@HOST:5432/BANCO`).

```bash
pg_dump "postgresql://USUARIO:SENHA@HOST:5432/BANCO?sslmode=require" \
  --schema-only \
  --no-owner \
  --no-privileges \
  --schema=public \
  --file=database/baseline/production-schema.sql
```

### Opção B: sem instalar nada, usando Docker

Troque `16` pela versão principal do servidor.

```bash
docker run --rm -v "$PWD/database/baseline:/out" postgres:16 \
  pg_dump "postgresql://USUARIO:SENHA@HOST:5432/BANCO?sslmode=require" \
  --schema-only --no-owner --no-privileges --schema=public \
  --file=/out/production-schema.sql
```

No PowerShell, troque `$PWD` por `${PWD}`.

### Cuidados

- `--schema-only` não exporta dados, mas o comando usa as credenciais de
  produção. Não cole a URL com senha em commits, issues ou chats.
- O arquivo fica em `database/baseline/production-schema.sql`. Revise antes de
  decidir se ele entra no repositório.
- Informe também a saída de `SELECT version();`.
