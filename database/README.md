# Banco de dados: migrações e baseline

## Situação atual

- Os schemas existentes foram criados pelo Hibernate (`spring.jpa.hibernate.ddl-auto=update`).
  Nenhum ambiente tem histórico de migrações ainda.
- O Flyway está instalado, mas **desligado por padrão** (`FLYWAY_ENABLED=false`).
- `src/main/resources/db/migration/V1__baseline.sql` reproduz o **schema do
  PostgreSQL local**, a partir de `database/baseline/local-docker-schema.sql`.
- O schema de **produção ainda não foi comparado**. A V1 só vale para produção
  depois que o dump de produção for idêntico ao snapshot local.

> Não ligue `FLYWAY_ENABLED` em nenhum banco existente sem antes registrar a
> baseline. Com o schema existente e sem a tabela `flyway_schema_history`, o
> Flyway recusa migrar e a aplicação não sobe. `baseline-on-migrate` fica
> `false` para que um schema desconhecido nunca seja marcado como versionado
> automaticamente, e a V1 nunca é executada sobre tabelas existentes.

## Arquivos

| Arquivo | O que é |
|---|---|
| `database/baseline/local-docker-schema.sql` | Snapshot do PostgreSQL **local** (Docker `pdv-postgres`, 16.15). **Não é o schema de produção.** |
| `src/main/resources/db/migration/V1__baseline.sql` | O snapshot local sem os metacomandos do `psql`, sem as linhas `SET` e sem a criação do schema `public`. Nenhuma definição foi alterada. |
| `target/schema-snapshots/entities-schema.sql` | Schema gerado pelas entidades (gerado pelo `PdvApiApplicationTests`, não versionado). |

## Diferenças conhecidas: banco × entidades

Mantidas de propósito na V1 (decisão registrada; as entidades não foram alteradas):

- `establishments.default_service_fee_percentage DEFAULT 0.00`
- `tables.active DEFAULT true`
- ordem física das colunas de `establishments`, `orders` e `tables`

O Hibernate não valida defaults nem a ordem das colunas, então elas não
impedem `ddl-auto=validate` (verificado em `BaselineHibernateValidateTest`).

## Como a V1 é validada (Testcontainers, PostgreSQL 16.15)

- `LocalBaselineSchemaTest`: aplica a V1 num banco vazio e compara o catálogo
  do PostgreSQL (colunas, tipos, nulidade, defaults, ordem das colunas,
  constraints, índices e demais objetos) com o snapshot local restaurado.
  Exige igualdade exata. Também ensaia o `flyway baseline` num banco que já
  tem tabelas e dados.
- `BaselineHibernateValidateTest`: sobe a aplicação com o schema criado só pela
  V1 e `ddl-auto=validate`.

Para atualizar o snapshot local, gere o dump de novo (comando no cabeçalho do
arquivo) e rode os testes: qualquer divergência da V1 aparece como falha.

## Baseline do banco local existente (preservando os dados)

**Executado em 2026-11-28 no banco local (`pdv-postgres`, banco `pdv`).**

| Verificação | Resultado |
|---|---|
| Backup `-Fc`, fora do repositório | `C:\Users\luska\pdv-backups\pdv-before-flyway-baseline-20261128-032722.dump` (SHA-256 `fee43d7d…615d915`) |
| Restauração em PostgreSQL 16.15 temporário | `pg_restore` sem erros |
| Dados restaurados × banco | 10 tabelas, mesma contagem e mesmo MD5 do conteúdo |
| Schema restaurado × `local-docker-schema.sql` | catálogo idêntico |
| `flyway baseline` (versão 1) | criou só `flyway_schema_history`, com uma linha `BASELINE` |
| Schema e dados após o baseline e após subir a aplicação | idênticos aos de antes |
| Aplicação com `FLYWAY_ENABLED=true` | `Current version of schema "public": 1` e `No migration necessary`, sem executar a V1 |

`FLYWAY_ENABLED=true` vale só para execuções locais. O padrão continua `false`.

Procedimento usado (repetir em outro banco local, se necessário):

1. **Backup completo** (estrutura e dados):

   ```bash
   docker exec pdv-postgres pg_dump -U postgres -d pdv -Fc -f /tmp/pdv-backup.dump
   docker cp pdv-postgres:/tmp/pdv-backup.dump ./pdv-backup.dump
   ```

2. **Validar a restauração** num banco separado, sem tocar no `pdv`:

   ```bash
   docker exec pdv-postgres createdb -U postgres pdv_restore_check
   docker exec pdv-postgres pg_restore -U postgres -d pdv_restore_check --no-owner /tmp/pdv-backup.dump
   ```

   Conferir que as tabelas e as quantidades de linhas batem com o `pdv` e só
   então remover o banco de conferência (`dropdb -U postgres pdv_restore_check`).

3. **Conferir que o schema local continua igual ao snapshot** (gerar o dump de
   novo e rodar `LocalBaselineSchemaTest`).

4. **Registrar a baseline** (marca a V1 como aplicada, sem executá-la e sem
   alterar tabelas ou dados), com a aplicação parada:

   ```bash
   # Docker Desktop (Windows/macOS): o host é alcançado por host.docker.internal
   docker run --rm flyway/flyway:11.14.1 \
     -url=jdbc:postgresql://host.docker.internal:5432/pdv -user=postgres -password=postgres \
     -baselineVersion=1 -baselineDescription="baseline do banco local existente" \
     baseline
   ```

5. Ligar `FLYWAY_ENABLED=true` só no ambiente local. `ddl-auto` continua
   `update` até todos os ambientes estarem com o Flyway estável.

Rollback: restaurar `pdv-backup.dump` ou remover a linha de baseline de
`flyway_schema_history` (a tabela é a única coisa criada pelo passo 4).

## V2: cartão associado ao pedido

- `V2__order_card_integrity.sql` cria `orders.card_id`, migra o cartão da mesa
  para as comandas OPEN e cria `ux_orders_open_table`, `ux_orders_open_card` e
  a FK composta `fk_orders_card_same_establishment`. `tables.card_id` fica
  preservada, sem uso pela aplicação.
- Antes de aplicar num banco existente: `database/checks/V2-precheck.sql`
  (somente leitura). Mesas com mais de um pedido OPEN abortam a V2 sem alterar nada.
- Rollback manual: `database/rollback/V2-rollback.sql` (com backup e aprovação).

> **Deploy:** o código a partir da V2 depende de `orders.card_id` preenchido pela
> migração. Não publique esta versão num ambiente com `FLYWAY_ENABLED=false`:
> com `ddl-auto=update`, o Hibernate criaria a coluna vazia, sem a migração dos
> vínculos nem os índices, e as comandas abertas deixariam de ser encontradas
> pelo cartão.

## V3 e V4: assinatura do estabelecimento

- `V3__establishment_subscription.sql`: `establishment_subscriptions` (uma por
  estabelecimento, ou pendente de associação com `owner_user_id`) e
  `stripe_events` (idempotência do webhook).
- `V4__migrate_legacy_subscriptions.sql`: migra `users.subscription_id` quando o
  dono tem exatamente um estabelecimento OWNER; sem estabelecimento, fica
  pendente; com mais de um, não migra. Revisão manual:
  `database/checks/V4-ambiguous-subscriptions.sql` (somente leitura).
- Regras: carência de 7 dias em `past_due`; em RESTRICTED, bloqueio de novas
  comandas, novos itens e cadastro comercial (403 `SUBSCRIPTION_INACTIVE`).
- Assinaturas migradas (`status_event_at` = 1970-01-01) ficam `unverified`
  (RESTRICTED) até a Stripe confirmar o estado real: pelo próximo webhook, por
  `POST /establishments/{id}/subscription/sync` (OWNER) ou na inicialização com
  `STRIPE_LEGACY_SYNC_ON_STARTUP=true`. Falha na consulta não altera o estado.
- Planos permitidos: `STRIPE_PLANS=MONTHLY:price_...,YEARLY:price_...`.

## V5: pagamentos de comanda

- `V5__order_payments.sql`: tabela `order_payments` (modalidade separada do
  provedor, FK composta comanda + estabelecimento, CHECKs de troco e de status,
  `client_request_id` único por estabelecimento) e, em `orders`, dispensa da
  taxa e congelamento do percentual no primeiro pagamento.
- Não aplicada no banco local nem em produção; validada só em PostgreSQL 16.15
  descartável (Testcontainers).

## Produção

1. Obter o dump de produção (abaixo).
2. Comparar com o snapshot local pelo mesmo método dos testes.
3. Se forem idênticos, a mesma V1 serve para produção. Se forem diferentes,
   **a V1 passa a ser a de produção**, e o banco local é ajustado a ela.
4. Registrar a baseline em produção (com backup) e ligar o Flyway.

Os passos 3 e 4 alteram o histórico de produção e exigem aprovação explícita.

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

## V6: ciclo do InfiniteTap e auditoria

- `V6__payment_lifecycle_and_audit.sql` (aditiva): estados `PENDING` e `CANCELED`
  em `order_payments` (com `reported_at` e dados de cancelamento) e a tabela
  `order_audit_events` (remoção de item com snapshot, dispensa/restauração da
  taxa e etapas do Tap). Sem registros retroativos.
- Validada em PostgreSQL 16.15 descartável; não aplicada no banco local.

## V7: contrato do InfiniteTap

- `V7__infinitetap_contract.sql` (aditiva): em `order_payments`, modalidade
  `tap_payment_method` (CREDIT/DEBIT), `installments` (1 a 12, mínimo R$ 1,00 por
  parcela, proibido no débito) e os dados do retorno do app (`reported_order_id`,
  `card_brand`, `device_user_id`, `device_access_id`, `merchant_handle`,
  `merchant_document`, `device_warning`). NSU e autorização reutilizam
  `transaction_nsu`/`authorization_code`. Colunas NULL para os pagamentos
  anteriores. Nova ação de auditoria `TAP_DEVICE_REPORT_REJECTED`.
- Validada em PostgreSQL 16.15 descartável; não aplicada no banco local.

## V8: configuração InfinitePay por estabelecimento

- `V8__establishment_infinitepay_config.sql` (aditiva): tabela
  `establishment_infinitepay_configs` (handle, documento só com dígitos, no máximo
  uma ativa por estabelecimento) e snapshot da conta enviada em `order_payments`
  (`infinitepay_config_id`, `sent_handle`, `sent_doc_number`), com FK composta
  para impedir conta de outro estabelecimento. Sem dados retroativos.
- Contrato completo para o Mobile: `docs/payments-api.md`.
- Validada em PostgreSQL 16.15 descartável; não aplicada no banco local.

## V9: documentos criptografados

- `V9__encrypt_documents.sql` (aditiva): `doc_number`, `sent_doc_number` e
  `merchant_document` passam a guardar `enc:<versao>:<base64>` (AES-256-GCM na
  aplicação, AAD amarrado ao estabelecimento). CHECKs `NOT VALID` recusam texto
  em qualquer escrita nova.
- Chaves só por ambiente ou secret manager, nunca no Git nem no banco:
  `DOCUMENT_ENCRYPTION_KEYS=v1:<base64 de 32 bytes>` e
  `DOCUMENT_ENCRYPTION_ACTIVE_KEY=v1`. Para gerar uma chave:
  `openssl rand -base64 32`.
- Rotação: adicionar `v2:<nova>` mantendo `v1`, trocar a ativa para `v2` e subir
  uma vez com `DOCUMENT_ENCRYPTION_MIGRATE_ON_STARTUP=true` (recriptografa tudo e
  converte documentos antigos em texto, se houver). Depois disso a `v1` pode sair.
- Sem chaves, a API sobe e as operações com documento respondem 503. Chaves
  malformadas impedem a inicialização.
- Validada em PostgreSQL 16.15 descartável; não aplicada no banco local.
