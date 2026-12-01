<div align="center">

# 🍻 CardOrder — API

**Backend do PDV para bares e restaurantes baseado em comandas com cartão NFC**

![Java](https://img.shields.io/badge/Java-25-orange?logo=openjdk)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.0.2-6DB33F?logo=springboot&logoColor=white)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-336791?logo=postgresql&logoColor=white)
![Redis](https://img.shields.io/badge/Redis-7.4-DC382D?logo=redis&logoColor=white)
![Flyway](https://img.shields.io/badge/Flyway-migrations-CC0200?logo=flyway&logoColor=white)
![Stripe](https://img.shields.io/badge/Stripe-assinaturas-635BFF?logo=stripe&logoColor=white)

</div>

---

## 📌 Resumo

O **CardOrder** é um PDV em que **cada cartão NFC é uma comanda**: o garçom aproxima o cartão, lança os itens e a conta é paga em dinheiro ou por aproximação (InfiniteTap), tudo controlado por esta API.

O Backend é a **fonte única da verdade**. Preços, taxa de serviço, totais, saldo, troco, permissões, estado das comandas, confirmação de pagamentos e validade da assinatura são decididos aqui. O app mobile (`pdv-mobile-application`, Expo/React Native) apenas reflete a API.

### O que a API faz

| Área | Destaques |
| --- | --- |
| 🔐 **Acesso** | JWT stateless, BCrypt, rate limit do login no Redis (429 + `Retry-After`), erros padronizados |
| 🏢 **Multiestabelecimento** | Usuário em vários estabelecimentos, papéis `OWNER` e `WAITER` por vínculo, cabeçalho `X-Establishment-Id` |
| 🧾 **Comandas** | Cartão NFC = comanda, uma comanda aberta por mesa e por cartão, preço congelado na inclusão do item |
| 💵 **Pagamentos** | Parciais e combinados, dinheiro com troco calculado no servidor, fechamento só com saldo zero |
| 📲 **InfiniteTap** | Início, retorno do app, conciliação manual pelo OWNER, reserva de saldo, auditoria completa |
| 🔒 **Dados sensíveis** | CPF/CNPJ da conta InfinitePay criptografados com AES-256-GCM, sempre mascarados nas respostas |
| 💳 **Assinatura** | Stripe por estabelecimento, carência de 7 dias em atraso, modo restrito sem bloquear o atendimento em andamento |

> 📘 O contrato completo de pagamentos e InfiniteTap, com exemplos e códigos de erro, está em [`docs/payments-api.md`](docs/payments-api.md).

---

## 🧰 Tecnologias

| Camada | Tecnologia |
| --- | --- |
| Linguagem | Java 25 |
| Framework | Spring Boot 4.0.2 (Web, Security, Data JPA, Validation) |
| Autenticação | JWT (jjwt 0.11.5, HS256) + BCrypt |
| Banco | PostgreSQL 16 + Hibernate |
| Migrations | Flyway |
| Cache / rate limit | Redis 7.4 (script Lua atômico) |
| Assinaturas | Stripe (`stripe-java`) |
| E-mail | Resend |
| Documentação | springdoc / Swagger UI |
| Testes | JUnit 5, Mockito, Testcontainers (PostgreSQL 16.15) |
| Build | Maven Wrapper |

---

## 🏗️ Arquitetura

```mermaid
flowchart LR
    MOBILE["📱 App mobile"] -->|JWT| API["☕ API Spring Boot"]
    API --> PG[("🐘 PostgreSQL")]
    API --> REDIS[("⚡ Redis")]
    API <-->|checkout, portal, webhooks| STRIPE["💳 Stripe"]
    API --> RESEND["✉️ Resend"]
    MOBILE -.->|Deep Link| TAP["📲 App InfinitePay"]
```

O código segue camadas em `com.lucasmaciel404.pdv_api`:

```text
controller/   rotas REST
service/      regras de negócio e verificações de acesso
repository/   Spring Data JPA
model/        entidades
dto/          contratos de entrada e saída (records)
security/     JWT, rate limit, contexto do estabelecimento
config/       segurança, Stripe, Resend, OpenAPI
```

---

## ✅ Pré-requisitos

| Ferramenta | Para quê |
| --- | --- |
| **JDK 25** | compilar e executar a API |
| **Docker** + Docker Compose | PostgreSQL e Redis locais; também é usado pelos testes (Testcontainers) |
| **Git** | clonar o repositório |
| Conta **Stripe** (modo teste) | chaves de API e do webhook de assinatura |
| Conta **Resend** | envio do e-mail de recuperação de senha |

> 💡 O Maven não precisa ser instalado: o projeto usa o Maven Wrapper (`mvnw` / `mvnw.cmd`).

---

## 🚀 Como iniciar a aplicação

### 1. Clone o repositório

```bash
git clone https://github.com/LucasMaciel404/pdv-api.git
cd pdv-api
```

### 2. Suba o PostgreSQL e o Redis

```bash
docker compose up -d
docker compose ps
```

| Serviço | Container | Porta |
| --- | --- | --- |
| PostgreSQL 16 (banco `pdv`, usuário e senha `postgres`) | `pdv-postgres` | `5432` |
| Redis 7.4 | `pdv-redis` | `6379` |

### 3. Gere a chave de criptografia de documentos

A chave protege os CPF/CNPJ das contas InfinitePay. Ela **nunca** vai para o Git, o `application.properties`, o banco ou as migrations.

No PowerShell (Windows):

```powershell
$bytes = New-Object byte[] 32
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
$rng.GetBytes($bytes)
[Convert]::ToBase64String($bytes)
$rng.Dispose()
```

No Linux ou macOS:

```bash
openssl rand -base64 32
```

> 🔑 Guarde o valor em um gerenciador de senhas. Sem ele, documentos já criptografados não podem ser lidos.

### 4. Configure as variáveis de ambiente

Defina as variáveis na sua IDE (no IntelliJ: **Run → Edit Configurations → Environment variables**), no terminal ou no provedor de hospedagem.

#### Obrigatórias

| Variável | Finalidade | Exemplo local |
| --- | --- | --- |
| `DB_URL` | URL JDBC do PostgreSQL | `jdbc:postgresql://localhost:5432/pdv` |
| `DB_USERNAME` | Usuário do banco | `postgres` |
| `DB_PASSWORD` | Senha do banco | `postgres` |
| `JWT_SECRET` | Segredo de assinatura do JWT (mínimo de 256 bits) | 🔒 não versionar |
| `JWT_EXPIRATION` | Validade do token, em milissegundos | `86400000` |
| `STRIPE_SECRET` | Chave secreta da Stripe | 🔒 `sk_test_...` |
| `WEBHOOK_STRIPE_SECRET` | Segredo do webhook da Stripe | 🔒 `whsec_...` |
| `RESEND_API_KEY` | Chave da API do Resend | 🔒 `re_...` |

#### Recomendadas

| Variável | Finalidade | Padrão |
| --- | --- | --- |
| `FLYWAY_ENABLED` | Aplica as migrations na inicialização | `false` |
| `DOCUMENT_ENCRYPTION_KEYS` | Chaves AES-256 no formato `v1:<base64>` (várias separadas por vírgula) | vazio |
| `DOCUMENT_ENCRYPTION_ACTIVE_KEY` | Versão usada para criptografar | vazio |
| `STRIPE_PLANS` | Planos permitidos no checkout: `MONTHLY:price_...,YEARLY:price_...` | vazio (nenhum plano) |

#### Opcionais

| Variável | Finalidade | Padrão |
| --- | --- | --- |
| `REDIS_HOST` / `REDIS_PORT` | Endereço do Redis | `localhost` / `6379` |
| `PORT` | Porta HTTP da API | `8080` |
| `LOGIN_RATE_LIMIT_MAX_ATTEMPTS` | Tentativas de login por janela | `5` |
| `LOGIN_RATE_LIMIT_WINDOW_SECONDS` | Janela do rate limit, em segundos | `60` |
| `DOCUMENT_ENCRYPTION_MIGRATE_ON_STARTUP` | Recriptografa documentos com a chave ativa (rotação) | `false` |
| `STRIPE_LEGACY_SYNC_ON_STARTUP` | Sincroniza com a Stripe assinaturas migradas ainda não confirmadas | `false` |

> ⚠️ Sem `DOCUMENT_ENCRYPTION_KEYS`, a API sobe normalmente, mas a configuração da conta InfinitePay e o início de pagamentos Tap respondem `503 DOCUMENT_ENCRYPTION_UNAVAILABLE`. Uma chave malformada impede a inicialização.
>
> ⚠️ Sem `STRIPE_PLANS`, todo checkout de assinatura é recusado.

### 5. Prepare o banco (Flyway)

O schema é versionado em `src/main/resources/db/migration` (V1 a V14). O código atual depende delas: rode a API com `FLYWAY_ENABLED=true` em qualquer banco usado com esta versão.

- **Banco novo:** inicie com `FLYWAY_ENABLED=true`. O Flyway cria tudo a partir da V1.
- **Banco existente sem histórico do Flyway:** registre o baseline antes, conforme [`database/README.md`](database/README.md).

> 🛡️ Antes de aplicar migrations em um banco com dados, faça um backup (`pg_dump -Fc`) e teste a restauração.

### 6. Execute os testes

Os testes de integração sobem um PostgreSQL 16.15 descartável com Testcontainers, então o **Docker precisa estar rodando**.

```powershell
.\mvnw.cmd test        # Windows
```

```bash
./mvnw test            # Linux / macOS
```

### 7. Inicie a API

```powershell
.\mvnw.cmd spring-boot:run   # Windows
```

```bash
./mvnw spring-boot:run       # Linux / macOS
```

Ou, no IntelliJ, execute a configuração **pdv-api**.

| Recurso | Endereço |
| --- | --- |
| API | `http://localhost:8080` |
| Swagger UI | `http://localhost:8080/swagger-ui/index.html` |
| OpenAPI (JSON) | `http://localhost:8080/v3/api-docs` |

Na inicialização, confira no log:

```text
Current version of schema "public": 9
Schema "public" is up to date. No migration necessary.
Started PdvApiApplication in ... seconds
```

> 💡 Para validar o schema sem que o Hibernate altere nada, use `SPRING_JPA_HIBERNATE_DDL_AUTO=validate`.

---

## 🔑 Permissões

O JWT carrega apenas o e-mail. O papel é resolvido no servidor, pelo vínculo do usuário com cada estabelecimento.

| Operação | OWNER | WAITER |
| --- | :---: | :---: |
| Abrir comanda e lançar itens | ✅ | ✅ |
| Remover itens de comanda aberta | ✅ | ✅ |
| Receber em dinheiro | ✅ | ✅ |
| Consultar o resumo financeiro | ✅ completo | ✅ só totais e dinheiro |
| Todas as etapas do InfiniteTap | ✅ | ❌ |
| Dispensar a taxa de serviço | ✅ | ❌ |
| Cadastro de produtos, mesas e cartões | ✅ | ❌ |
| Conta InfinitePay do estabelecimento | ✅ | ❌ |
| Assinatura e cobrança | ✅ | ❌ |

---

## 🧭 Rotas principais

> A referência completa e atualizada é o **Swagger**. Abaixo, um mapa das áreas.

| Base | Assunto |
| --- | --- |
| `/auth` | cadastro, login, recuperação de senha |
| `/me` | usuário logado, vínculos e estado da assinatura de cada estabelecimento; troca do nome (`PATCH /me`) e da senha (`POST /me/password`) |
| `/establishments` | estabelecimentos e vínculos |
| `/establishments/{id}/members` | funcionários: listar, alterar papel (OWNER/WAITER/KITCHEN), remover vínculo |
| `/establishments/{id}/kitchen` | cozinha do estabelecimento, fila de produção e estados de preparo |
| `/notifications` | notificações do usuário (ex.: pedido pronto) |
| `/ws` | tempo real (STOMP sobre WebSocket, JWT no CONNECT): fila da cozinha e notificações |
| `/establishments/{id}/service-fee` | taxa de serviço do estabelecimento (vale para comandas novas) |
| `/establishment-join-requests` | pedidos de entrada como garçom |
| `/establishments/{id}/subscription` | sincronização da assinatura com a Stripe |
| `/establishments/{id}/infinitepay-config` | conta InfinitePay do estabelecimento |
| `/products`, `/tables`, `/card` | catálogo, mesas e cartões NFC |
| `/order` | comandas e itens, fechamento, cancelamento (`/order/cancel/{id}`) e histórico (`/order/history`) |
| `/order/{id}/payments` | resumo financeiro, dinheiro, InfiniteTap e conciliação |
| `/order/{id}/…/refunds` | estornos manuais de pagamentos de comandas fechadas |
| `/dashboard` | indicadores do estabelecimento (bruto e líquido de estornos) |
| `/stripe` | checkout, portal do cliente e webhook |

### Erros

Todas as falhas seguem o mesmo formato:

```json
{
  "status": 409,
  "code": "BALANCE_DUE",
  "message": "A comanda ainda tem saldo a pagar (R$ 17,50).",
  "path": "/order/close/8b1c...",
  "timestamp": "2026-11-28T16:00:00Z",
  "fields": []
}
```

| Status | Quando |
| --- | --- |
| `400` | validação (`VALIDATION_ERROR`) ou regra de entrada |
| `401` | token ausente, inválido ou expirado |
| `403` | sem permissão, usuário inativo ou assinatura restrita |
| `404` | recurso inexistente ou de outro estabelecimento |
| `409` | conflito de estado (saldo, mesa ocupada, pagamento pendente...) |
| `422` | retorno do InfiniteTap com `order_id` divergente |
| `429` | excesso de tentativas de login |
| `503` | criptografia de documentos não configurada |

---

## 💵 Fluxo de atendimento

```mermaid
sequenceDiagram
    participant G as Garçom / Dono
    participant API as CardOrder API
    participant IP as App InfinitePay

    G->>API: lê o cartão NFC e abre a comanda
    G->>API: lança itens (preço vem do produto)
    G->>API: consulta o saldo
    alt Dinheiro
        G->>API: registra valor recebido
        API-->>G: troco calculado, pagamento CONFIRMED
    else InfiniteTap (só OWNER)
        G->>API: inicia a tentativa (reserva o saldo)
        API-->>G: dados do Deep Link
        G->>IP: abre o app e cobra
        IP-->>G: retorno (NSU, autorização...)
        G->>API: envia o retorno → DEVICE_REPORTED
        G->>API: confere o extrato e confirma → CONFIRMED
    end
    G->>API: fecha a comanda (só com saldo zero)
```

- **Somente pagamentos `CONFIRMED` quitam o saldo.** O retorno do app InfinitePay nunca confirma nada sozinho.
- Valores pendentes ficam reservados para evitar cobrança duplicada. Recusar ou cancelar libera a reserva.
- Remoção de itens, dispensa da taxa e cada etapa do Tap ficam registradas na auditoria.

---

## 🗄️ Banco de dados

| Migration | Conteúdo |
| --- | --- |
| V1 | baseline do schema original |
| V2 | integridade entre comanda, mesa e cartão |
| V3 / V4 | assinatura por estabelecimento e migração das assinaturas antigas |
| V5 | pagamentos de comanda |
| V6 | ciclo do InfiniteTap e auditoria |
| V7 | contrato oficial do InfiniteTap (modalidade, parcelas, retorno do app) |
| V8 | conta InfinitePay por estabelecimento |
| V9 | documentos criptografados |

Procedimentos de baseline, backup, verificação e rollback: [`database/README.md`](database/README.md).

---

## 🔒 Segurança

- 🚫 Nenhum segredo no repositório. Tudo vem de variáveis de ambiente ou de um secret manager.
- 🔐 Senhas com BCrypt; JWT sem dados de permissão nas claims.
- 🔄 Trocar ou redefinir a senha encerra as sessões: tokens emitidos antes da troca deixam de valer (V14).
- ⏱️ Rate limit distribuído no login. Se o Redis cair, o login continua funcionando (*fail-open*).
- 🧮 Valores, status e permissões enviados pelo cliente nunca são aceitos como verdade.
- 🪪 CPF/CNPJ com AES-256-GCM, amarrados ao estabelecimento, mascarados nas respostas e nunca registrados em log.
- 🔁 Rotação de chave: adicione `v2`, torne-a ativa e inicie uma vez com `DOCUMENT_ENCRYPTION_MIGRATE_ON_STARTUP=true`.

---

## 🛣️ Próximos passos

- [ ] Homologar o InfiniteTap no aplicativo InfinitePay real
- [ ] Integrar o app mobile às rotas de pagamento
- [ ] Relatórios operacionais e financeiros
- [ ] Controle de caixa
- [ ] Encaminhamento de pedidos para cozinha e bar
- [ ] Logs estruturados, métricas e alertas
- [ ] Pipeline de CI/CD
- [ ] Proxy reverso confiável e múltiplas instâncias

---

<div align="center">

Feito com ☕ por **Lucas Maciel**

</div>
