# CardOrder API — manual oficial de integração Mobile

Manual de integração entre o Backend do CardOrder (`pdv-api`) e o app Mobile (`pdv-mobile-application`). Foi escrito a partir do código do repositório, que é a fonte da verdade. Um desenvolvedor Mobile deve conseguir implementar todas as integrações sem abrir o código Java.

- **Base auditada:** `main` = `homolog` = `ceb5073` (inclui a V11, código do cartão único por estabelecimento). 15 controllers e 59 rotas REST (57 ativas e 2 removidas, que respondem 410), mais o Swagger.
- **Adicionado depois da base auditada:** `GET /order/history`, histórico de pedidos ([seção 6.5](#65-histórico-de-pedidos--get-orderhistory-owner-e-waiter-ctx)), a gestão de funcionários em `/establishments/{establishmentId}/members` ([seção 5.6](#56-funcionários--establishmentsestablishmentidmembers-owner)), a configuração da taxa de serviço em `/establishments/{establishmentId}/service-fee` ([seção 5.7](#57-taxa-de-serviço--establishmentsestablishmentidservice-fee)), o cancelamento de comanda em `POST /order/cancel/{orderId}` ([seção 6.6](#66-cancelamento-de-comanda--post-ordercancelorderid-owner-e-waiter-ctx), migration V12) os estornos de pagamento ([seção 7.9](#79-estornos-owner-ctx), migration V13) e o perfil e a troca de senha em `PATCH /me` e `POST /me/password` ([seção 5.8](#58-perfil-e-senha--patch-me-e-post-mepassword-autenticado), migration V14). Com eles, 20 controllers e 74 rotas (72 ativas).
- **Módulo de cozinha (V15):** cozinha do estabelecimento, papel `KITCHEN`, tickets de produção gerados por `POST /order/items`, notificações `/notifications` e tempo real STOMP em `/ws` ([seção 19](#19-cozinha-notificações-e-tempo-real); contrato completo em [kitchen-realtime.md](kitchen-realtime.md)).
- **Detalhes do módulo financeiro:** [payments-api.md](payments-api.md) (dinheiro, InfiniteTap, conciliação, auditoria). Este manual traz o resumo e as regras que o Mobile precisa; o `payments-api.md` aprofunda os mesmos contratos, sem contradizê-los.
- **Swagger da instância em execução:** `GET /swagger-ui/index.html` (público).
- **PRECISA VALIDAR** marca o que não foi possível confirmar só pelo código ou pelos testes.
- Todos os IDs, e-mails, documentos e valores dos exemplos são **fictícios**.

## Sumário

1. [Convenções gerais](#1-convenções-gerais)
2. [Catálogo completo de rotas](#2-catálogo-completo-de-rotas)
3. [Autenticação](#3-autenticação)
4. [Contexto do estabelecimento](#4-contexto-do-estabelecimento)
5. [Usuário, estabelecimentos e entrada de funcionários](#5-usuário-estabelecimentos-e-entrada-de-funcionários)
6. [Operação: produtos, mesas, cartões e comandas](#6-operação-produtos-mesas-cartões-e-comandas)
7. [Contratos financeiros](#7-contratos-financeiros)
8. [InfinitePay Tap](#8-infinitepay-tap)
9. [Assinaturas e Stripe](#9-assinaturas-e-stripe)
10. [Dashboard](#10-dashboard)
11. [DTOs, tipos TypeScript e enums](#11-dtos-tipos-typescript-e-enums)
12. [Erros da API](#12-erros-da-api)
13. [Matriz de permissões](#13-matriz-de-permissões)
14. [Segurança](#14-segurança)
15. [Fluxos operacionais](#15-fluxos-operacionais)
16. [Funcionalidades ausentes e limitações](#16-funcionalidades-ausentes-e-limitações)
17. [Divergências conhecidas e PRECISA VALIDAR](#17-divergências-conhecidas-e-precisa-validar)
18. [Checklist oficial de integração](#18-checklist-oficial-de-integração)
19. [Cozinha, notificações e tempo real](#19-cozinha-notificações-e-tempo-real)

---

## 1. Convenções gerais

| Tema | Regra |
|---|---|
| Base URL | `http://<host>:8080` (porta configurável por `PORT`). Sem prefixo de versão. |
| Autenticação | `Authorization: Bearer <jwt>` em toda rota, exceto as públicas (`/auth/**`, `/stripe/webhook`, Swagger). |
| Contexto do estabelecimento | Header `X-Establishment-Id` nas rotas listadas na [seção 4](#4-contexto-do-estabelecimento). |
| Corpo | JSON (`Content-Type: application/json`). Outro tipo → 415 `UNSUPPORTED_MEDIA_TYPE`; JSON malformado → 400 `BAD_REQUEST`. |
| Dinheiro | Número JSON em **reais**, com 2 casas (`27.50`), `BigDecimal` no Java. **Não** é em centavos. Única exceção: `amountInCents` (inteiro) na resposta do início do InfiniteTap, feito para o deep link. Os campos de entrada com `@Digits(integer = 10, fraction = 2)` recusam mais de 2 casas (400). Arredondamento do servidor: `HALF_UP`. |
| Percentual | Número de 0 a 100 com 2 casas (`10.00` = 10%). |
| UUID | String `xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx`. UUID inválido no path → 400 `BAD_REQUEST` ("Parâmetro com formato inválido."). |
| `LocalDateTime` | String ISO-8601 **sem fuso** (`2026-11-28T14:31:00.123456`), no relógio do servidor. Campos: `createdAt`/`closedAt` de comanda, produto, mesa, cartão, estabelecimento e usuário; `subscriptionDate` legado. PRECISA VALIDAR: a fração de segundos varia de 0 a 6 casas; o parser do Mobile deve aceitar todas. |
| `Instant` | String ISO-8601 em UTC com `Z` (`2026-11-28T17:31:36.123Z`). Campos: pagamentos, incidentes, assinatura (`graceEndsAt`, `currentPeriodEnd`), configuração InfinitePay e `timestamp` do erro. |
| Enums | Strings em maiúsculas, sensíveis a maiúsculas e minúsculas ([seção 11.3](#113-enums)). A única saída em minúsculas é `paymentMethod` da resposta do início do Tap (`credit`/`debit`), feita para o deep link. |
| `null` | Campos anuláveis vêm como `null`; o código não configura omissão de nulos no JSON. |
| Booleanos | `true`/`false`. Alguns são `Boolean` no Java (podem ser `null` em dados antigos): `active` de produto, mesa, cartão e estabelecimento; `occupied` da mesa; `establishmentActive` do `/me`. Trate `null` como "não confirmado", nunca como `true`. |

### 1.1 Corpo de erro (todas as rotas)

```json
{
  "status": 409,
  "code": "BALANCE_DUE",
  "message": "A comanda ainda tem saldo a pagar (R$ 17,50).",
  "path": "/order/close/00000000-0000-4000-8000-000000000101",
  "timestamp": "2026-11-28T17:31:36.123Z",
  "fields": []
}
```

- `code` é estável: o Mobile deve decidir pelo `code` (e pelo `status`), nunca pelo texto.
- `message` é texto para exibição. Há mensagens em português e algumas antigas em inglês (comanda e itens).
- `fields` só vem preenchido em `VALIDATION_ERROR`: `[{ "field": "price", "message": "..." }]`. O texto de cada `message` vem do Bean Validation e depende do idioma da JVM do servidor; associe o erro ao campo pelo `field`.
- Erros sem código próprio recebem um código genérico pelo status: 400 `BAD_REQUEST`, 401 `UNAUTHENTICATED`, 403 `PERMISSION_DENIED`, 404 `NOT_FOUND`, 405 `METHOD_NOT_ALLOWED`, 409 `CONFLICT`, 415 `UNSUPPORTED_MEDIA_TYPE`, 429 `RATE_LIMITED`, 5xx `INTERNAL_ERROR`. Outros status sem código próprio caem em `BAD_REQUEST`.
- Erros inesperados (500) nunca expõem stack trace: `message` = "Erro interno. Tente novamente mais tarde."

---

## 2. Catálogo completo de rotas

Legenda:
- **Permissão:** **Público** (sem token); **Autenticado** (qualquer JWT válido, com ou sem vínculo); **OWNER**/**WAITER** (papel no estabelecimento resolvido pelo servidor); **Próprio** (só sobre o próprio usuário do token); **Interno** (não é para o Mobile).
- **Ctx:** a rota lê `X-Establishment-Id` ([seção 4](#4-contexto-do-estabelecimento)). "—" = o estabelecimento vem do path ou do corpo (ou não se aplica).
- **Op:** exige assinatura operacional (`OPERATIONAL` ou `GRACE`); com `RESTRICTED` responde 403 `SUBSCRIPTION_INACTIVE`.

| Módulo | Método | Endpoint | Auth | Permissão | Ctx | Op | Descrição |
|---|---|---|---|---|---|---|---|
| Auth | POST | `/auth/register` | Não | Público | — | — | Cadastro de usuário |
| Auth | POST | `/auth/login` | Não | Público | — | — | Login, devolve JWT |
| Auth | POST | `/auth/forgot-password` | Não | Público | — | — | Envia e-mail com token de redefinição |
| Auth | POST | `/auth/reset-password` | Não | Público | — | — | Redefine a senha com o token |
| Usuário | GET | `/me` | Sim | Autenticado | — | — | Usuário, vínculos, papéis e assinaturas |
| Usuário | PATCH | `/me` | Sim | Próprio | — | — | Altera o próprio nome |
| Usuário | POST | `/me/password` | Sim | Próprio | — | — | Troca a própria senha e encerra as sessões |
| Usuário | POST | `/users/by-ids` | Sim | OWNER | Sim | — | Nomes e e-mails de usuários ligados ao estabelecimento |
| Estabelecimento | POST | `/establishments` | Sim | Autenticado com assinatura pendente operacional | — | — | Cria estabelecimento e vínculo OWNER |
| Estabelecimento | GET | `/establishments` | Sim | Autenticado | — | — | Estabelecimentos **ativos** (busca para pedir entrada) |
| Estabelecimento | GET | `/establishments/{id}` | Sim | OWNER ou WAITER (vínculo) | — | — | Dados básicos de um estabelecimento |
| Estabelecimento | GET | `/establishments/user/{userId}` | Sim | Próprio | Sim | — | Um vínculo do próprio usuário (legado; prefira `/me`) |
| Estabelecimento | PUT | `/establishments/{id}` | Sim | OWNER | — | — | Altera nome e `active` |
| Estabelecimento | DELETE | `/establishments/{id}` | Sim | OWNER | — | — | Desativa (`active=false`) |
| Estabelecimento | GET | `/establishments/{establishmentId}/service-fee` | Sim | OWNER, WAITER | — | — | Taxa de serviço configurada |
| Estabelecimento | PUT | `/establishments/{establishmentId}/service-fee` | Sim | OWNER | — | Sim | Altera a taxa de serviço (vale para comandas novas) |
| Vínculo | POST | `/establishments/{establishmentId}` | Sim | OWNER | — | — | Confirma vínculo WAITER já aceito (legado, opcional) |
| Vínculo | GET | `/establishments/establishment/{establishmentId}/user/{userId}/waiter` | Sim | Próprio ou OWNER | — | — | `true` se o usuário é WAITER ali |
| Funcionários | GET | `/establishments/{establishmentId}/members` | Sim | OWNER | — | — | Membros do estabelecimento |
| Funcionários | PATCH | `/establishments/{establishmentId}/members/{userId}/role` | Sim | OWNER | — | — | Altera o papel (OWNER, WAITER ou KITCHEN) |
| Funcionários | DELETE | `/establishments/{establishmentId}/members/{userId}` | Sim | OWNER | — | — | Remove o vínculo (a conta continua) |
| Solicitação | POST | `/establishment-join-requests` | Sim | Autenticado | — | — | Pede entrada como funcionário |
| Solicitação | GET | `/establishment-join-requests/me` | Sim | Próprio | — | — | Solicitações do próprio usuário |
| Solicitação | GET | `/establishment-join-requests/establishment/{establishmentId}` | Sim | OWNER | — | — | Todas as solicitações do estabelecimento |
| Solicitação | GET | `/establishment-join-requests/establishment/{establishmentId}/pending` | Sim | OWNER | — | — | Só as pendentes |
| Solicitação | PATCH | `/establishment-join-requests/{requestId}/status` | Sim | OWNER | — | — | Aceita ou recusa (o aceite cria o vínculo WAITER) |
| Solicitação | DELETE | `/establishment-join-requests/{requestId}` | Sim | Próprio | — | — | Cancela a própria solicitação pendente |
| Assinatura | POST | `/stripe/checkout` | Sim | Autenticado (OWNER se informar estabelecimento) | — | — | URL do checkout Stripe |
| Assinatura | POST | `/stripe/portal` | Sim | Autenticado | — | — | URL do portal do cliente Stripe |
| Assinatura | POST | `/establishments/{establishmentId}/subscription/sync` | Sim | OWNER | — | — | Reconsulta a Stripe e devolve o estado |
| Assinatura | POST | `/stripe/webhook` | Não | **Interno** (Stripe, assinatura `Stripe-Signature` verificada) | — | — | Não usar no Mobile |
| InfinitePay | GET | `/establishments/{establishmentId}/infinitepay-config` | Sim | OWNER | — | — | Conta InfinitePay ativa (documento mascarado) |
| InfinitePay | PUT | `/establishments/{establishmentId}/infinitepay-config` | Sim | OWNER | — | — | Cria ou atualiza a conta |
| InfinitePay | DELETE | `/establishments/{establishmentId}/infinitepay-config` | Sim | OWNER | — | — | Desativa a conta |
| Produto | GET | `/products` | Sim | OWNER, WAITER | Sim | — | Produtos **ativos** do contexto |
| Produto | GET | `/products/{id}` | Sim | OWNER, WAITER | Sim | — | Um produto ativo |
| Produto | POST | `/products` | Sim | OWNER (do `establishment` do corpo) | — | Sim | Cria produto |
| Produto | POST | `/products/batch` | Sim | OWNER (do `establishment` do corpo) | — | Sim | Cria vários |
| Produto | PUT | `/products/{id}` | Sim | OWNER (do `establishment` do corpo) | — | Sim | Altera produto ativo |
| Produto | DELETE | `/products/{id}` | Sim | OWNER | Sim | Sim | Desativa |
| Mesa | GET | `/tables/establishment/{establishmentId}` | Sim | OWNER, WAITER | — | — | Mesas com ocupação |
| Mesa | GET | `/tables/{id}` | Sim | OWNER, WAITER | — | — | Uma mesa |
| Mesa | GET | `/tables/card/{cardId}` | Sim | OWNER, WAITER | — | — | Mesa da comanda aberta do cartão (UUID) |
| Mesa | POST | `/tables` | Sim | OWNER | — | Sim | Cria (ou reativa) mesa |
| Mesa | PUT | `/tables/{id}` | Sim | OWNER | — | Sim | Altera o número |
| Mesa | DELETE | `/tables/{id}` | Sim | OWNER | — | Sim | Desativa |
| Mesa | PATCH | `/tables/{id}/card` | Sim | — | — | — | **Removida**: sempre 410 `TABLE_CARD_LINK_REMOVED` |
| Cartão | GET | `/card` | Sim | OWNER | Sim | — | Cartões do contexto (inclui inativos) |
| Cartão | POST | `/card` | Sim | OWNER (do `estabilishment` do corpo) | — | Sim | Cadastra (ou reativa) cartão |
| Cartão | DELETE | `/card/{cardId}` | Sim | OWNER | Sim | Sim | Desativa |
| Comanda | GET | `/order/by-card/{cardCode}` | Sim | OWNER, WAITER | Sim | — | Comanda aberta do cartão |
| Comanda | POST | `/order/by-card/{cardCode}` | Sim | OWNER, WAITER | Sim | Sim | Abre comanda vazia |
| Comanda | POST | `/order/items` | Sim | OWNER, WAITER | Sim | Sim | Inclui itens (abre a comanda se preciso) |
| Comanda | DELETE | `/order/items/{itemId}` | Sim | OWNER, WAITER | Sim | — | Remove item (auditado) |
| Comanda | POST | `/order/close/{orderId}` | Sim | OWNER, WAITER | Sim | — | Fecha com saldo zero |
| Comanda | POST | `/order/cancel/{orderId}` | Sim | OWNER, WAITER | Sim | — | Cancela comanda aberta sem pagamento confirmado nem tentativa em andamento |
| Comanda | GET | `/order/history` | Sim | OWNER, WAITER | Sim | — | Histórico paginado de pedidos, com filtros de período e status |
| Financeiro | GET | `/order/{orderId}/payments` | Sim | OWNER, WAITER | Sim | — | Resumo financeiro |
| Financeiro | POST | `/order/{orderId}/payments/cash` | Sim | OWNER, WAITER | Sim | — | Pagamento em dinheiro |
| Financeiro | PUT | `/order/{orderId}/service-fee-waiver` | Sim | OWNER | Sim | — | Dispensa ou restaura a taxa |
| Estorno | POST | `/order/{orderId}/payments/{paymentId}/refunds` | Sim | OWNER | Sim | — | Solicita estorno (nasce `PENDING`) |
| Estorno | GET | `/order/{orderId}/payments/{paymentId}/refunds` | Sim | OWNER | Sim | — | Estornos do pagamento |
| Estorno | GET | `/order/{orderId}/refunds` | Sim | OWNER | Sim | — | Estornos da comanda |
| Estorno | POST | `/order/{orderId}/refunds/{refundId}/confirm` | Sim | OWNER | Sim | — | Confirma que o valor foi devolvido |
| Estorno | POST | `/order/{orderId}/refunds/{refundId}/fail` | Sim | OWNER | Sim | — | Registra que o estorno não foi realizado |
| Estorno | POST | `/order/{orderId}/refunds/{refundId}/cancel` | Sim | OWNER | Sim | — | Cancela a solicitação |
| InfiniteTap | POST | `/order/{orderId}/payments/infinitepay-tap/start` | Sim | OWNER | Sim | — | Inicia tentativa (`PENDING`) |
| InfiniteTap | POST | `/order/{orderId}/payments/{paymentId}/device-report` | Sim | OWNER | Sim | — | Repassa o retorno do app InfinitePay |
| InfiniteTap | POST | `/order/{orderId}/payments/{paymentId}/confirm` | Sim | OWNER | Sim | — | Conciliação: confirma |
| InfiniteTap | POST | `/order/{orderId}/payments/{paymentId}/reject` | Sim | OWNER | Sim | — | Conciliação: recusa |
| InfiniteTap | POST | `/order/{orderId}/payments/{paymentId}/cancel` | Sim | OWNER | Sim | — | Cancela tentativa `PENDING` |
| InfiniteTap | GET | `/order/{orderId}/payments/{paymentId}` | Sim | OWNER | Sim | — | Detalhe do pagamento (conciliação) |
| InfiniteTap | POST | `/order/{orderId}/payments/infinitepay-tap` | Sim | — | — | — | **Removida**: sempre 410 `TAP_LEGACY_ROUTE_REMOVED` |
| Dashboard | GET | `/dashboard/establishment/{establishmentId}` | Sim | OWNER (estabelecimento ativo) | — | — | Indicadores de vendas |
| Cozinha | POST | `/establishments/{establishmentId}/kitchen` | Sim | OWNER | — | Sim | Cria a cozinha (uma por estabelecimento) |
| Cozinha | GET | `/establishments/{establishmentId}/kitchen` | Sim | OWNER, WAITER, KITCHEN | — | — | Cozinha do estabelecimento (404 `KITCHEN_NOT_FOUND`) |
| Cozinha | GET | `/establishments/{establishmentId}/kitchen/tickets` | Sim | OWNER, KITCHEN | — | — | Fila de produção, por `ticketNumber` |
| Cozinha | GET | `/establishments/{establishmentId}/kitchen/tickets/{ticketId}` | Sim | OWNER, KITCHEN | — | — | Detalhe do ticket |
| Cozinha | PATCH | `/establishments/{establishmentId}/kitchen/tickets/{ticketId}/status` | Sim | OWNER, KITCHEN | — | — | `IN_PREPARATION` ou `READY` (READY notifica quem enviou) |
| Notificações | GET | `/notifications` | Sim | Próprio (OWNER, WAITER, KITCHEN) | Sim | — | Notificações do usuário, paginadas |
| Notificações | GET | `/notifications/unread-count` | Sim | Próprio | Sim | — | Quantidade de não lidas |
| Notificações | POST | `/notifications/{notificationId}/read` | Sim | Próprio | Sim | — | Marca como lida (idempotente) |
| Notificações | POST | `/notifications/read-all` | Sim | Próprio | Sim | — | Marca todas como lidas |
| Tempo real | WS | `/ws` (STOMP) | JWT no CONNECT | conforme o destino | — | — | Fila da cozinha e notificações ([seção 19](#19-cozinha-notificações-e-tempo-real)) |
| Docs | GET | `/swagger-ui/index.html`, `/v3/api-docs` | Não | Público | — | — | Documentação OpenAPI |

### 2.1 Separação por público

| Público | Rotas |
|---|---|
| **Sem autenticação** | `/auth/register`, `/auth/login`, `/auth/forgot-password`, `/auth/reset-password`, Swagger |
| **Qualquer autenticado** (mesmo sem vínculo) | `GET /me`, `GET /establishments`, `POST /establishments` (com assinatura pendente), `POST /establishment-join-requests`, `GET /establishment-join-requests/me`, `DELETE /establishment-join-requests/{id}` (próprio), `POST /stripe/checkout`, `POST /stripe/portal`, `GET /establishments/user/{userId}` (próprio), consulta WAITER (próprio) |
| **OWNER e WAITER** | consulta de estabelecimento, produtos (leitura), mesas (leitura), comanda (consultar, abrir, incluir, remover item, fechar), resumo financeiro, pagamento em dinheiro |
| **Somente OWNER** | alterar/desativar estabelecimento, confirmar vínculo, decidir solicitações, `/users/by-ids`, sincronizar assinatura, configuração InfinitePay, escrita de produtos e mesas, todo o módulo de cartões, dispensa de taxa, todo o InfiniteTap, dashboard |
| **Interno** | `POST /stripe/webhook` (chamado pela Stripe) |
| **Removidas (410)** | `PATCH /tables/{id}/card`, `POST /order/{orderId}/payments/infinitepay-tap` |

---

## 3. Autenticação

### 3.1 Cadastro — `POST /auth/register` (público)

Body (`RegisterUserRequest`):

| Campo | Tipo | Obrigatório | Regras |
|---|---|---|---|
| `name` | string | sim | não vazio, máx. 100 |
| `email` | string | sim | e-mail válido, máx. 100, único |
| `password` | string | sim | mín. 6 |
| `role` | string | não | **ignorado**: todo cadastro recebe `USER`. Valor fora do enum (`USER`, `WAITER`, `OWNER`) → 400 de corpo inválido; não envie o campo |

Resposta **201** (`RegisterUserResponse`):

```json
{ "id": "00000000-0000-4000-8000-000000000001", "name": "Ana Exemplo", "email": "ana@exemplo.com",
  "role": "USER", "active": true, "createdAt": "2026-11-28T10:00:00.123" }
```

- Erros: 400 `VALIDATION_ERROR`; 409 `EMAIL_ALREADY_REGISTERED`; 502 `STRIPE_UNAVAILABLE`.
- O cadastro cria um cliente na Stripe antes de gravar o usuário. Se a Stripe falhar, nada é gravado e o usuário pode tentar de novo.
- Efeito: cria `users` (senha com BCrypt, `role=USER`, `stripeCustomerId`). **Não** devolve token: chame o login em seguida.

### 3.2 Login — `POST /auth/login` (público)

Body (`LoginUserRequest`): `{ "email": "ana@exemplo.com", "password": "******" }`. `email` (válido) e `password` são obrigatórios.

Resposta **200** (`LoginResponseDTO`):

```json
{
  "token": "<jwt>",
  "user": {
    "id": "00000000-0000-4000-8000-000000000001", "name": "Ana Exemplo", "email": "ana@exemplo.com",
    "role": "USER", "stripeCustomerId": "cus_exemplo", "subscriptionId": null,
    "subscriptionActive": false, "subscriptionDate": null
  }
}
```

- `user.role` é o papel **global legado** (normalmente `USER`), **não** o papel no estabelecimento. Use o `/me`.
- `user.subscriptionActive` é legado: `true` se o usuário for OWNER de algum estabelecimento com assinatura operacional. `subscriptionId` e `subscriptionDate` são colunas antigas, só informativas. A fonte de verdade da assinatura é o `/me`.
- `user.stripeCustomerId`: identificador do cliente na Stripe. O Mobile não precisa dele; não o exiba nem o use para decisões.
- Erros: 400 `VALIDATION_ERROR`; 401 `INVALID_CREDENTIALS` (mesma resposta para e-mail inexistente e senha errada); 403 `USER_INACTIVE`; 429 `RATE_LIMITED`.
- **Rate limit** por IP: cada `POST /auth/login` (com ou sem sucesso) consome uma tentativa. Padrão: 5 por janela de 60 s (`LOGIN_RATE_LIMIT_MAX_ATTEMPTS` / `LOGIN_RATE_LIMIT_WINDOW_SECONDS`). Toda resposta do login traz `X-RateLimit-Remaining`; o 429 traz `Retry-After` (segundos). Com o Redis fora do ar, o login segue sem limite.

### 3.3 JWT

- HS256, `subject` = e-mail, com `iat` e `exp`. **Não** carrega papel nem estabelecimento.
- Expiração: `JWT_EXPIRATION`, em milissegundos, sem valor padrão no código. PRECISA VALIDAR o valor em cada ambiente.
- Não há refresh token nem logout no servidor. Logout = apagar o token no Mobile.
- **Troca de senha encerra as sessões (V14):** depois de `POST /me/password` ou de `POST /auth/reset-password`, todo token emitido **antes** da troca responde 401 `TOKEN_INVALID`, em qualquer aparelho, inclusive o da própria requisição. Os tokens trazem a claim `iat_ms` (instante de emissão em milissegundos), e a comparação é feita por ela: um token emitido antes da troca é recusado mesmo que seja do mesmo segundo, e o token do login feito logo depois vale. Tokens emitidos por versões anteriores, sem `iat_ms`, são comparados pelo `iat` em segundos (um token desses emitido no mesmo segundo da troca continua válido até o `exp`). Usuários que nunca trocaram a senha mantêm os tokens até o `exp`. Não há outra forma de revogar um token. O Mobile não precisa ler nenhuma claim.
- Ao receber 401 `TOKEN_EXPIRED`, `TOKEN_INVALID` ou `TOKEN_MISSING`, o Mobile deve apagar o token e voltar ao login.
- Envio: `Authorization: Bearer <jwt>` (um interceptor do Axios). Um token inválido enviado a uma rota pública (como o login) é ignorado, sem erro.

### 3.4 Recuperação de senha

- `POST /auth/forgot-password` `{ "email" }` (`email` válido e obrigatório) → **200** sem corpo. Responde 200 também para e-mail não cadastrado, para não revelar quais e-mails existem. Se o usuário existir, gera um token (UUID) válido por **30 minutos** e o envia por e-mail (Resend).
- `POST /auth/reset-password` `{ "token", "newPassword" }` (`newPassword` mín. 6) → **200** sem corpo. Token inválido, já usado ou expirado → 400 `BAD_REQUEST` (distinga pela `message`: "Token inválido", "Token já utilizado", "Token expirado"). A redefinição encerra as sessões abertas com a senha anterior ([seção 3.3](#33-jwt)).
- Usuário logado que sabe a senha atual: use `POST /me/password` ([seção 5.8](#58-perfil-e-senha--patch-me-e-post-mepassword-autenticado)).
- PRECISA VALIDAR: conteúdo e link do e-mail. O token vai no corpo do e-mail; o Mobile precisa de uma tela onde o usuário cole ou receba o token.

---

## 4. Contexto do estabelecimento

O servidor descobre o usuário pelo token e o estabelecimento pelo **vínculo** (`UserEstablishment`) desse usuário. Papel e vínculo nunca vêm do cliente.

### 4.1 Rotas que leem `X-Establishment-Id`

São as rotas sem estabelecimento no path ou no corpo:

- `GET /card`, `DELETE /card/{cardId}`;
- `GET /products`, `GET /products/{id}`, `DELETE /products/{id}`;
- todas as rotas `/order/**` (comanda, itens, fechamento, histórico, resumo financeiro, dinheiro, dispensa de taxa, InfiniteTap);
- `GET /establishments/user/{userId}`;
- `POST /users/by-ids`.

### 4.2 Rotas que não leem o header

O estabelecimento vem do path ou do corpo, e o servidor confere o vínculo com ele: `/tables/**`, `POST /card` (`estabilishment`), `POST/PUT /products` e `/products/batch` (`establishment`), `/establishments/{id}/**`, `/establishment-join-requests/**`, `/dashboard/**`, `/stripe/**`, `/me`, `/auth/**`. Enviar o header nessas rotas não muda nada.

### 4.3 Resolução nas rotas com header

| Situação | Resultado |
|---|---|
| Header com UUID de um estabelecimento em que o usuário tem vínculo | usa esse vínculo |
| Header com UUID de estabelecimento sem vínculo do usuário | 403 `MEMBERSHIP_REQUIRED` |
| Header com valor que não é UUID | 400 `INVALID_ESTABLISHMENT_ID` |
| Sem header e com um único vínculo | usa esse vínculo |
| Sem header e com vários vínculos | 400 `ESTABLISHMENT_CONTEXT_REQUIRED` |
| Sem header e sem vínculo | 403 `MEMBERSHIP_REQUIRED` |

- O resolvedor **não** recusa estabelecimento inativo. Algumas operações recusam por conta própria: escrita de mesas e dashboard respondem 403 "Estabelecimento inativo".
- Depois de resolvido o vínculo, cada rota confere o papel (OWNER/WAITER) e, quando aplicável, a assinatura.

### 4.4 Como o Mobile deve tratar o contexto

1. Depois do login, chame `GET /me` e escolha o estabelecimento ativo entre `establishments[]`. Com um só vínculo, use-o direto; com vários, mostre uma tela de escolha.
2. Guarde o `establishmentId` ativo (contexto + AsyncStorage) e envie **sempre** o header `X-Establishment-Id` nas rotas da seção 4.1, mesmo com um único vínculo: assim nada quebra quando o usuário ganhar um segundo vínculo.
3. Para trocar de estabelecimento, troque o valor salvo e recarregue produtos, mesas, cartões e comandas. Não existe chamada de servidor para "trocar".
4. Use o `role` e o `subscription` **do item ativo** do `/me` para decidir o que mostrar.
5. Ao receber 403 `MEMBERSHIP_REQUIRED` ou 400 `ESTABLISHMENT_CONTEXT_REQUIRED`, recarregue o `/me` e refaça a escolha (o vínculo pode ter sido criado, removido ou o estabelecimento desativado).

---

## 5. Usuário, estabelecimentos e entrada de funcionários

### 5.1 `GET /me` (autenticado)

Resposta **200** (`MeResponse`):

```json
{
  "id": "00000000-0000-4000-8000-000000000001",
  "name": "Ana Exemplo",
  "email": "ana@exemplo.com",
  "establishments": [
    {
      "establishmentId": "00000000-0000-4000-8000-0000000000a1",
      "establishmentName": "Bar Exemplo",
      "establishmentActive": true,
      "role": "OWNER",
      "subscription": { "access": "OPERATIONAL", "stripeStatus": "active",
                        "graceEndsAt": null, "currentPeriodEnd": "2026-12-28T12:00:00Z" }
    },
    {
      "establishmentId": "00000000-0000-4000-8000-0000000000b2",
      "establishmentName": "Café Exemplo",
      "establishmentActive": true,
      "role": "WAITER",
      "subscription": { "access": "GRACE", "stripeStatus": "past_due",
                        "graceEndsAt": "2026-12-03T12:00:00Z", "currentPeriodEnd": "2026-11-30T12:00:00Z" }
    }
  ],
  "pendingSubscription": null
}
```

| Campo | Significado |
|---|---|
| `id`, `name`, `email` | usuário do token |
| `establishments[]` | um item por vínculo, ordenado por nome; lista vazia se não houver vínculo |
| `establishmentId`, `establishmentName` | identificação do estabelecimento |
| `establishmentActive` | estado do estabelecimento (`false` = desativado pelo OWNER) |
| `role` | papel **neste** estabelecimento: `OWNER` ou `WAITER` |
| `subscription.access` | `OPERATIONAL`, `GRACE` ou `RESTRICTED` ([seção 9](#9-assinaturas-e-stripe)) |
| `subscription.stripeStatus` | status bruto da Stripe (`active`, `trialing`, `past_due`, `canceled`…), `"none"` sem assinatura ou `"unverified"` (migrada, ainda não sincronizada) |
| `subscription.graceEndsAt` | fim da carência, só em `GRACE`; `null` nos demais |
| `subscription.currentPeriodEnd` | fim do período pago, quando conhecido |
| `pendingSubscription` | assinatura paga antes de existir estabelecimento (ainda não associada), no mesmo formato de `subscription`; `null` se não houver |

- A assinatura é **do estabelecimento**, não do usuário: um WAITER vê a assinatura do estabelecimento em que trabalha.
- O `/me` nunca traz senha, `stripeCustomerId` nem dados de cobrança.
- Os campos globais legados do usuário (`subscriptionActive` do login) não aparecem aqui e não autorizam nada.
- Erros: só os de autenticação (401 `TOKEN_*`, 403 `USER_INACTIVE`).
- Para alterar o nome ou a senha: [seção 5.8](#58-perfil-e-senha--patch-me-e-post-mepassword-autenticado).

### 5.2 Estabelecimentos

**`POST /establishments`** (autenticado) — body `CreateEstablishmentRequest`:

| Campo | Tipo | Obrigatório | Regras |
|---|---|---|---|
| `name` | string | sim | não vazio, máx. 150 |
| `defaultServiceFeePercentage` | number | não | 0 a 100, até 2 casas; ausente ou `null` = 0 |

- Campos desconhecidos são ignorados (`id` e `active` enviados não têm efeito; `active` nasce `true`).
- Pré-requisito: o usuário precisa ter uma **assinatura pendente operacional** (checkout feito sem estabelecimento). Sem ela: 403 `SUBSCRIPTION_REQUIRED`.
- Resposta **201** `CreateEstablishmentResponse`: `{ "id", "name", "active", "createdAt" }`.
- Efeitos: cria o estabelecimento, cria o vínculo `OWNER` do usuário e associa a assinatura pendente ao estabelecimento.
- Erros: 400 `VALIDATION_ERROR`; 403 `SUBSCRIPTION_REQUIRED`.

**`GET /establishments`** (autenticado) → 200 `{ "establishments": [ { "id", "name", "active", "createdAt" } ] }`. Só estabelecimentos **ativos**, ordenados por nome. É a busca usada para pedir entrada; está aberta a qualquer usuário autenticado por esse motivo.

**`GET /establishments/{id}`** (vínculo OWNER ou WAITER) → 200 `{ "id", "name", "active", "createdAt" }`. Sem vínculo → 403; id inexistente → 404.

**`GET /establishments/user/{userId}`** (legado; só o próprio `userId`, outro → 403). Lê o header: com header, o vínculo daquele estabelecimento; sem header e com um vínculo, ele; vários → 400 `ESTABLISHMENT_CONTEXT_REQUIRED`; nenhum → 404. Resposta 200 `{ "id", "name", "active", "createdAt", "role" }`. Prefira o `/me`.

**`PUT /establishments/{id}`** (OWNER) — body `{ "name": "Novo nome", "active": true }`: `name` obrigatório (não vazio, máx. 150); `active` opcional, ausente mantém o valor atual. **Não** altera a taxa de serviço (use [`PUT /establishments/{establishmentId}/service-fee`](#57-taxa-de-serviço--establishmentsestablishmentidservice-fee)). Resposta 200 `{ "id", "name", "active", "createdAt" }`. Erros: 400 `VALIDATION_ERROR`; 403 não OWNER.

**`DELETE /establishments/{id}`** (OWNER) → 204. Só marca `active=false`; nenhum dado é apagado.

### 5.3 Vínculos

**`POST /establishments/{establishmentId}`** (OWNER) — confirmação de vínculo, contrato legado:

```json
{ "userId": "00000000-0000-4000-8000-000000000002", "role": "WAITER" }
```

- `role=WAITER`: exige solicitação **ACCEPTED** do usuário (senão 409). Como o aceite já cria o vínculo, esta chamada só confirma (idempotente). Vínculo existente com outro papel → 409.
- `role=OWNER`: aceito só para o próprio OWNER (confirmação); para outro usuário → 403.
- Outro papel → 400. Usuário inexistente → 404.
- Resposta 200 `{ "id", "userId", "establishmentId", "role" }`.
- No fluxo atual a chamada é **opcional**: aprovar a solicitação já basta.
- Depois que o OWNER remove o funcionário ([seção 5.6](#56-funcionários--establishmentsestablishmentidmembers-owner)), esta rota responde 409 para ele: as solicitações foram apagadas com o vínculo. Para voltar, o usuário pede entrada de novo.

**`GET /establishments/establishment/{establishmentId}/user/{userId}/waiter`** → 200 `true`/`false` (corpo JSON booleano). Só o próprio usuário (`userId` = token) ou o OWNER do estabelecimento; os demais → 403. Prefira o `role` do `/me`.

### 5.4 Solicitações de entrada

| Rota | Quem chama | Corpo | Resposta | Regras e erros |
|---|---|---|---|---|
| `POST /establishment-join-requests` | quem quer entrar | `{ "establishmentId": "uuid" }` (`userId` é ignorado: vale o usuário do token) | 201 `JoinRequestResponse` | 400 sem `establishmentId`; 404 estabelecimento inexistente; 409 `ALREADY_MEMBER`, `JOIN_REQUEST_PENDING_EXISTS` |
| `GET /establishment-join-requests/me` | quem quer entrar | — | 200 lista | só as do usuário do token |
| `DELETE /establishment-join-requests/{requestId}` | quem quer entrar | — | 204 | só o autor; não pendente → 409 `JOIN_REQUEST_NOT_PENDING`; de outro usuário → 404 |
| `GET /establishment-join-requests/establishment/{establishmentId}` | OWNER | — | 200 lista | todas; não OWNER → 403 |
| `GET /establishment-join-requests/establishment/{establishmentId}/pending` | OWNER | — | 200 lista | só `PENDING`; não OWNER → 403 |
| `PATCH /establishment-join-requests/{requestId}/status` | OWNER | `{ "status": "ACCEPTED" }` ou `"REJECTED"` | 200 `JoinRequestResponse` | OWNER do estabelecimento da solicitação. `PENDING` ou `null` → 400. Repetir a mesma decisão é idempotente (e garante o vínculo no aceite). Mudar uma decisão já tomada → 409 `JOIN_REQUEST_ALREADY_DECIDED` |

- `JoinRequestResponse`: `{ "id", "establishmentId", "userId", "status" }`, com `status` `PENDING`, `ACCEPTED` ou `REJECTED`.
- A resposta não traz o nome do estabelecimento: o solicitante combina com `GET /establishments`. Para os nomes dos solicitantes, o OWNER usa `POST /users/by-ids`.
- **O aceite cria o vínculo WAITER no servidor.** O novo funcionário vê o vínculo no próximo `GET /me`.
- **Quem pede entrada nunca chama as rotas `/establishment/{id}`**: elas são do OWNER e respondem 403 para os demais. Para acompanhar o próprio pedido, use `GET /establishment-join-requests/me`.

### 5.5 Usuários — `POST /users/by-ids` (OWNER, Ctx)

Body: array de UUIDs `["uuid", "uuid"]`. Resposta 200 `[{ "id", "name", "email" }]`, só de usuários com solicitação ou vínculo no estabelecimento do contexto; os demais ids são omitidos sem erro. WAITER → 403.

### 5.6 Funcionários — `/establishments/{establishmentId}/members` (OWNER)

Gestão dos vínculos do estabelecimento. **Somente OWNER**, inclusive para listar: WAITER, usuário sem vínculo e estabelecimento inexistente recebem 403 `PERMISSION_DENIED`. O estabelecimento vem do path, e o servidor confere o vínculo OWNER de quem chama (o header `X-Establishment-Id` é ignorado). O membro é identificado pelo `userId`, o mesmo do `/me` e das solicitações de entrada.

**Regras**
- Papéis atribuíveis: `OWNER` e `WAITER`. `USER` é recusado (400 `INVALID_ROLE`).
- O estabelecimento pode ter **mais de um OWNER**, mas precisa manter sempre **pelo menos um OWNER com a conta ativa**. Rebaixar ou remover o último responde 409 `LAST_OWNER`. Um OWNER com a conta desativada não conta como o OWNER restante.
- Um OWNER pode rebaixar ou remover a si mesmo se outro OWNER ativo continuar. Depois disso, perde o acesso administrativo imediatamente.
- WAITER não altera papel nenhum, nem o próprio.
- **Remover apaga só o vínculo.** A conta do usuário continua na plataforma, com os vínculos que tiver em outros estabelecimentos. Na mesma transação, as solicitações de entrada desse usuário **neste** estabelecimento são apagadas, para que um aceite antigo (ou a rota legada `POST /establishments/{establishmentId}`) não recrie o vínculo. O usuário pode pedir entrada de novo pelo fluxo normal.
- Alterações e remoções são atômicas e serializadas por estabelecimento: duas operações simultâneas nunca deixam o estabelecimento sem OWNER.
- Não exige assinatura operacional: tirar o acesso de alguém continua possível em `RESTRICTED`.
- Não há rota que apague a conta global de um usuário.

**`GET /establishments/{establishmentId}/members`** → 200, lista com os OWNERs primeiro, depois os WAITERs, por nome. Sem paginação, como as demais listas de cadastro (mesas, cartões, solicitações). Um estabelecimento sem funcionários devolve só o(s) OWNER(s).

```json
[
  { "userId": "00000000-0000-4000-8000-000000000001", "name": "Ana Souza", "email": "ana@example.com", "role": "OWNER", "userActive": true },
  { "userId": "00000000-0000-4000-8000-000000000002", "name": "Bruno Lima", "email": "bruno@example.com", "role": "WAITER", "userActive": true }
]
```

- `userActive`: a conta do usuário está ativa na plataforma. O vínculo em si não tem estado próprio nem data de associação no modelo atual, então esses dados não são devolvidos.
- Nunca traz senha, token, dados da Stripe nem o papel global do usuário.

**`PATCH /establishments/{establishmentId}/members/{userId}/role`** — body `{ "role": "OWNER" }` ou `{ "role": "WAITER" }` → 200 com o membro atualizado (mesmo formato da lista). Mesmo papel atual: 200, sem alteração.

**`DELETE /establishments/{establishmentId}/members/{userId}`** → 204, sem corpo.

| Erro | Quando |
|---|---|
| 400 `INVALID_ROLE` | `role` = `USER` |
| 400 `VALIDATION_ERROR` | `role` ausente (`fields[0].field = "role"`) |
| 400 `BAD_REQUEST` | `role` desconhecido (ex.: `ADMIN`), JSON malformado ou `userId`/`establishmentId` que não é UUID |
| 401 | token ausente, inválido ou expirado |
| 403 `PERMISSION_DENIED` | quem chama não é OWNER do estabelecimento do path (inclusive WAITER, sem vínculo, outro estabelecimento ou id inexistente) |
| 404 `MEMBER_NOT_FOUND` | o `userId` não tem vínculo com **este** estabelecimento (inclusive membro de outro estabelecimento) |
| 409 `LAST_OWNER` | a operação deixaria o estabelecimento sem nenhum OWNER ativo |

Depois de alterar ou remover a si mesmo, o Mobile deve recarregar o `/me`: o papel ou o vínculo mudou.

### 5.8 Perfil e senha — `PATCH /me` e `POST /me/password` (autenticado)

Sempre do **próprio** usuário, identificado pelo token. Não há `userId` no path nem no corpo, e nenhuma rota altera dados de outro usuário. A consulta continua sendo `GET /me` ([seção 5.1](#51-get-me-autenticado)).

**`PATCH /me`** — altera o perfil. Só o **nome** é editável.

```json
{ "name": "Ana Souza" }
```

- `name`: obrigatório, não vazio, até 100 caracteres; espaços nas pontas são removidos.
- `email`: pode ser reenviado **igual ao atual** (ignorado). Um e-mail diferente → 400 `EMAIL_CHANGE_NOT_SUPPORTED`, com a mesma resposta para e-mail livre ou já cadastrado (não revela outras contas). O projeto não tem verificação de e-mail, e o e-mail identifica o usuário no JWT e no cliente Stripe; por isso a troca fica bloqueada até existir esse fluxo.
- Qualquer outro campo (`role`, `active`, `establishments`, `id`, `password`, `subscriptionActive`, `stripeCustomerId`…) → 400 `PROFILE_FIELD_NOT_EDITABLE`, sem alterar nada. Papel, estado da conta e vínculos nunca mudam por aqui.
- Resposta 200: o mesmo `MeResponse` de `GET /me`, com os vínculos intactos. Nunca traz senha, hash, token ou dados de cobrança.

**`POST /me/password`** — troca a senha.

```json
{ "currentPassword": "senha-atual", "newPassword": "nova-senha" }
```

- `currentPassword`: obrigatória e correta.
- `newPassword`: obrigatória, **6 a 72 caracteres**, no máximo **72 bytes** (limite do BCrypt; acentos ocupam 2 bytes). É a mesma regra mínima do cadastro e da redefinição. Precisa ser diferente da atual.
- Resposta **204** sem corpo. A senha é guardada com o mesmo BCrypt do cadastro e do login. Nenhuma senha, hash ou token é devolvido ou registrado em log.
- **Depois da troca, o token usado nesta requisição e todos os anteriores deixam de valer** (401 `TOKEN_INVALID`). O Mobile deve apagar o token, levar ao login e entrar com a senha nova.
- **Limite de tentativas:** por usuário, com a mesma configuração do login (`LOGIN_RATE_LIMIT_*`, padrão 5 por 60 s). Acima dele → 429 `RATE_LIMITED`. Com o Redis indisponível, segue sem limite, como o login.

| Erro | Rota | Quando |
|---|---|---|
| 400 `VALIDATION_ERROR` | ambas | `name` ausente, vazio ou com mais de 100 caracteres; senha ausente; nova senha com menos de 6 ou mais de 72 caracteres, ou mais de 72 bytes |
| 400 `BAD_REQUEST` | ambas | JSON malformado |
| 400 `PROFILE_FIELD_NOT_EDITABLE` | `PATCH /me` | campo além de `name` e `email` |
| 400 `EMAIL_CHANGE_NOT_SUPPORTED` | `PATCH /me` | `email` diferente do atual |
| 400 `CURRENT_PASSWORD_INCORRECT` | `POST /me/password` | senha atual errada (não é 401: a sessão continua até a troca) |
| 400 `NEW_PASSWORD_SAME_AS_CURRENT` | `POST /me/password` | nova senha igual à atual |
| 401 `TOKEN_*` | ambas | sem token, token inválido, expirado ou anterior à última troca de senha |
| 403 `USER_INACTIVE` | ambas | conta desativada |
| 429 `RATE_LIMITED` | `POST /me/password` | muitas tentativas |

### 5.7 Taxa de serviço — `/establishments/{establishmentId}/service-fee`

Percentual da taxa de serviço que o estabelecimento aplica às comandas. O estabelecimento vem do path e o servidor confere o vínculo de quem chama (o header `X-Establishment-Id` é ignorado).

| Rota | Quem | Corpo | Sucesso |
|---|---|---|---|
| `GET /establishments/{establishmentId}/service-fee` | OWNER, WAITER | — | 200 `ServiceFeeConfig` |
| `PUT /establishments/{establishmentId}/service-fee` | OWNER, assinatura operacional | `{ "serviceFeePercentage": 12.5 }` | 200 `ServiceFeeConfig` atualizado |

```json
{ "establishmentId": "00000000-0000-4000-8000-0000000000e1", "serviceFeePercentage": 12.50 }
```

**Validação do `serviceFeePercentage`**
- Número JSON de **0 a 100**, com **até 2 casas** (a mesma precisão do banco, `numeric(5,2)`). A entrada **não é arredondada**: `10.555` é recusado. A resposta sempre traz 2 casas (`12.5` → `12.50`).
- `0` desativa a cobrança para as comandas novas.
- Obrigatório: ausente ou `null` → 400.
- `NaN`, `Infinity`, texto, booleano, lista ou objeto → 400.
- Enviar o mesmo valor atual: 200, sem alteração.

**Como a configuração afeta as comandas**
- **Comandas novas:** ao ser aberta, cada comanda grava o percentual configurado naquele momento (snapshot). O total dela é calculado com esse percentual até o fechamento.
- **Comandas já abertas:** não mudam. Elas já têm o próprio percentual gravado.
- **Comandas abertas antes desta versão, sem percentual gravado:** na primeira alteração da taxa, são congeladas, na mesma transação, no percentual que já estavam usando. O total delas não muda.
- **Comandas fechadas, pagamentos e histórico:** nunca são recalculados.
- **Dispensa da taxa** (`PUT /order/{orderId}/service-fee-waiver`): continua valendo por comanda. Restaurar a taxa volta ao percentual gravado na comanda, não à configuração atual.
- **Cálculo e arredondamento:** continuam no servidor. `serviceFeeAmount = subtotal × percentual / 100`, com 2 casas e `HALF_UP` ([seção 7.2](#72-semântica-e-cálculo-dos-campos)).
- **Estabelecimentos existentes:** mantêm o percentual que já tinham, definido na criação (ausente = 0). Nada muda até o OWNER alterar.

| Erro | Quando |
|---|---|
| 400 `VALIDATION_ERROR` | valor negativo, acima de 100, com mais de 2 casas, ausente ou `null` (`fields[0].field = "serviceFeePercentage"`) |
| 400 `BAD_REQUEST` | `NaN`, `Infinity`, texto, booleano, lista, objeto ou JSON malformado; `establishmentId` que não é UUID |
| 401 | token ausente, inválido ou expirado |
| 403 `PERMISSION_DENIED` | GET: sem vínculo OWNER/WAITER. PUT: quem chama não é OWNER do estabelecimento do path (inclusive WAITER, outro estabelecimento ou id inexistente) |
| 403 `SUBSCRIPTION_INACTIVE` | PUT com a assinatura do estabelecimento em `RESTRICTED`. A consulta continua permitida |

---

## 6. Operação: produtos, mesas, cartões e comandas

### 6.1 Produtos

`ProductRequest` (POST, PUT e cada item do batch):

| Campo | Tipo | Obrigatório | Regras |
|---|---|---|---|
| `name` | string | sim | não vazio |
| `price` | number (reais) | sim | > 0 |
| `establishment` | uuid | sim | o usuário precisa ser OWNER dele |
| `description` | string | não | |
| `category` | string | não | texto livre, sem lista fixa |

`ProductResponse`: `{ "id", "name", "description", "category", "price", "active", "createdAt", "establishmentId" }`.

| Rota | Sucesso | Regras e erros |
|---|---|---|
| `GET /products` | 200 lista | Ctx; só **ativos**; OWNER e WAITER |
| `GET /products/{id}` | 200 | Ctx; inativo ou de outro estabelecimento → 404 |
| `POST /products` | 201 | OWNER, Op; 400 `VALIDATION_ERROR`; 404 estabelecimento |
| `POST /products/batch` | 201 lista | array de `ProductRequest`; vazio → 400; estabelecimentos diferentes no mesmo lote → 400 |
| `PUT /products/{id}` | 200 | OWNER, Op; o produto precisa estar ativo e pertencer ao `establishment` do corpo, senão 404 |
| `DELETE /products/{id}` | 204 | OWNER, Op, Ctx; já inativo → 404. O produto só fica inativo; itens já lançados mantêm o preço |

O preço alterado vale só para itens incluídos depois. Itens já lançados mantêm o preço congelado.

### 6.2 Mesas e ocupação

`TableResponse`:

```json
{ "id": "…", "number": 3, "status": "CLOSED", "createdAt": "…", "establishmentId": "…",
  "cardId": "…", "active": true, "occupied": true, "openOrderId": "…" }
```

| Campo | Significado |
|---|---|
| `occupied` | existe comanda `OPEN` na mesa. Calculado no servidor a cada consulta |
| `openOrderId` | id da comanda aberta da mesa, ou `null` |
| `cardId` | **UUID** do cartão da comanda aberta, ou `null`. Não existe vínculo fixo entre cartão e mesa |
| `status` | legado: `OPEN` = livre, `CLOSED` = ocupada. Prefira `occupied` |
| `active` | `false` = mesa desativada; continua na listagem |

| Rota | Corpo | Sucesso | Regras e erros |
|---|---|---|---|
| `GET /tables/establishment/{establishmentId}` | — | 200 lista | vínculo exigido (403 sem vínculo). Inclui mesas **inativas**: filtre `active === true` no PDV |
| `GET /tables/{id}` | — | 200 | 404 inexistente; 403 sem vínculo |
| `GET /tables/card/{cardId}` | — | 200 | `cardId` é o **UUID** do cartão (não o código NFC); 404 se o cartão não tem comanda aberta |
| `POST /tables` | `{ "number": 3, "establishment": "uuid" }` (`number` ≥ 1; ambos obrigatórios) | 201 | OWNER, estabelecimento ativo, Op. Número já usado por mesa ativa → 409; por mesa inativa → **reativa** a mesa existente |
| `PUT /tables/{id}` | `{ "number": 4 }` (≥ 1) | 200 | OWNER, Op. Número de outra mesa do estabelecimento (ativa ou inativa) → 409 |
| `DELETE /tables/{id}` | — | 204 | OWNER, Op; com comanda aberta → 409 `TABLE_OCCUPIED` |
| `PATCH /tables/{id}/card` | — | 410 `TABLE_CARD_LINK_REMOVED` | removida: o cartão é ligado à comanda, não à mesa |

**Regras de ocupação:**
- Uma mesa tem no máximo **uma** comanda `OPEN`; um cartão está em no máximo **uma** comanda `OPEN`. O banco garante isso com índices únicos, inclusive sob concorrência.
- A mesa fica ocupada quando a comanda é aberta (`POST /order/by-card/{cardCode}` ou o primeiro `POST /order/items`) e é liberada, junto com o cartão, quando a comanda é fechada (`POST /order/close/{orderId}`).
- **Como impedir a seleção de mesa ocupada:** no seletor de mesas, mostre só `active === true` e desabilite `occupied === true`, a não ser que seja a mesa da comanda do próprio cartão lido (`openOrderId` igual ao `orderId` da comanda do cartão). Mesmo assim, o servidor é quem decide: trate 409 `TABLE_OCCUPIED` recarregando a lista de mesas.

### 6.3 Cartões NFC (somente OWNER)

`CardResponse` (DTO próprio, **não** é a entidade JPA; não há objeto `establishment` aninhado):

```json
{ "id": "00000000-0000-4000-8000-0000000000e5", "cardCode": "04A1B2C3", "active": true,
  "createdAt": "2026-11-28T14:31:00.123", "establishmentId": "00000000-0000-4000-8000-0000000000a1" }
```

| Rota | Corpo | Sucesso | Regras e erros |
|---|---|---|---|
| `GET /card` | — | 200 `CardResponse[]` | Ctx; inclui cartões inativos; WAITER → 403 |
| `POST /card` | `{ "cardId": "04A1B2C3", "active": true, "estabilishment": "uuid" }` | 201 `CardResponse` | OWNER, Op. Detalhes abaixo |
| `DELETE /card/{cardId}` | — | 204 | `cardId` = **UUID** do cartão. Ctx, OWNER, Op. Em comanda aberta → 409 `CARD_IN_USE`; já inativo → 409 `CONFLICT` |

Regras do `POST /card`:
- `cardId` é o **código lido do NFC** (vira `cardCode`). `estabilishment` (grafia legada, com "i") é obrigatório. `active` é ignorado.
- O código é único **dentro do estabelecimento** (V11). O mesmo cartão físico pode ser cadastrado em estabelecimentos diferentes, e cada um só enxerga o seu.
- Código já ativo no estabelecimento → 409 `CONFLICT`; código inativo → o cartão é **reativado** (201 com o mesmo `id`).
- Estabelecimento inexistente → 404; não OWNER → 403.

O WAITER não lista nem cadastra cartões: ele só **lê** o NFC e usa o código nas rotas de comanda.

### 6.4 Comandas e itens (OWNER e WAITER, Ctx)

**Visão da comanda** (`GetOrderByCardIdResponse`), usada por `GET /order/by-card/{cardCode}` **e** por `POST /order/items`:

```json
{
  "orderId": "00000000-0000-4000-8000-000000000101",
  "status": "OPEN",
  "tableNumber": 3,
  "items": [
    { "id": "00000000-0000-4000-8000-0000000001f1", "quantity": 2, "price": 12.50,
      "product": { "id": "00000000-0000-4000-8000-0000000000d4", "name": "Cerveja", "unitPrice": 12.50 } }
  ],
  "subtotalAmount": 25.00,
  "serviceFeePercentage": 10.00,
  "serviceFeeAmount": 2.50,
  "totalAmount": 27.50,
  "serviceFeeWaived": false,
  "createdAt": "2026-11-28T14:31:00.123",
  "closedAt": null
}
```

- `orderId` e `status` são **strings** neste DTO.
- `items[].price`: preço unitário **congelado** quando o item foi incluído. `items[].product.unitPrice`: preço **atual** do produto, só informativo. O subtotal usa `price`.
- Os totais são calculados pelo servidor com a mesma regra do resumo financeiro ([seção 7.2](#72-semântica-e-cálculo-dos-campos)).
- A visão **não** traz pagamentos nem saldo: para cobrar, use `GET /order/{orderId}/payments`.

| Rota | Corpo | Sucesso | Regras e erros |
|---|---|---|---|
| `GET /order/by-card/{cardCode}` | — | 200 visão | `cardCode` = código NFC. Cartão inexistente no contexto → 404 `"Card not found"`; cartão sem comanda aberta → 404 `"Card not linked to any table."` (cartão livre). Funciona com cartão inativo |
| `POST /order/by-card/{cardCode}` | `{ "table": "uuid" }` | 201 `{ "id", "status", "tableNumber" }` | Abre comanda **vazia**. Op. Cartão em comanda aberta → 409 `CARD_IN_USE`; mesa ocupada → 409 `TABLE_OCCUPIED`; cartão ou mesa inativos → 409 `CARD_INACTIVE` / `TABLE_INACTIVE`; 404 cartão ou mesa |
| `POST /order/items` | `AddItemsRequest` | 200 visão | Op. Detalhes abaixo |
| `DELETE /order/items/{itemId}?reason=texto` | — | 204 | `reason` opcional (vai para a auditoria `ITEM_REMOVED`). Só em comanda aberta (409 `CONFLICT`). Não pode deixar o total abaixo do pago + reservado → 409 `PAYMENTS_EXCEED_TOTAL`. Item de outro estabelecimento → 404. **Não** exige assinatura operacional |
| `POST /order/close/{orderId}` | — | 204 | Ver [seção 7.6](#76-fechamento) |
| `POST /order/cancel/{orderId}` | `{ "reason": "texto" }` (opcional) | 200 | Ver [seção 6.6](#66-cancelamento-de-comanda--post-ordercancelorderid-owner-e-waiter-ctx) |

Body de `POST /order/items`:

```json
{ "cardCode": "04A1B2C3", "tableId": "00000000-0000-4000-8000-0000000000c3",
  "items": [ { "productId": "00000000-0000-4000-8000-0000000000d4", "quantity": 2 } ] }
```

Regras do `POST /order/items`:
- Se o cartão e a mesa estão livres, **abre a comanda** e inclui os itens.
- Se o cartão já tem comanda aberta **nesta** mesa, inclui nela.
- Cartão com comanda em outra mesa → 409 `CARD_IN_USE`; mesa com comanda de outro cartão → 409 `TABLE_OCCUPIED`.
- Produto inativo → 409 `PRODUCT_INACTIVE`; produto, mesa ou cartão inexistente ou de outro estabelecimento → 404.
- 400 se faltar `cardCode`, `tableId` ou itens, se `productId` for nulo ou se `quantity` ≤ 0.
- Incluir de novo um produto que já está na comanda **soma** à quantidade do item existente.
- `items[].price` existe no DTO (`PedidoDTO`), mas é **ignorado**: o preço vem do produto no servidor. O Mobile não define o preço do item.

Não existe rota para alterar a quantidade de um item: remova o item e inclua de novo.

### 6.6 Cancelamento de comanda — `POST /order/cancel/{orderId}` (OWNER e WAITER, Ctx)

Cancela uma comanda **aberta** (`OPEN → CANCELED`). O estabelecimento é o do contexto ([seção 4](#4-contexto-do-estabelecimento)). Body opcional:

```json
{ "reason": "Cliente desistiu" }
```

- `reason`: opcional, até 255 caracteres. Espaços nas pontas são removidos; em branco = sem motivo.
- Sem body: cancela sem motivo.

**Resposta 200** (`OrderCancellation`):

```json
{
  "orderId": "00000000-0000-4000-8000-000000000101",
  "status": "CANCELED",
  "tableNumber": 3,
  "cardCode": "04A1B2C3",
  "createdAt": "2026-11-29T12:00:00",
  "canceledAt": "2026-11-29T12:42:10.123456Z",
  "canceledByUserId": "00000000-0000-4000-8000-000000000002",
  "canceledByName": "Bruno Lima",
  "cancelReason": "Cliente desistiu",
  "subtotalAmount": 25.00,
  "serviceFeePercentage": 10.00,
  "serviceFeeWaived": false,
  "serviceFeeAmount": 2.50,
  "totalAmount": 27.50
}
```

**Regras**
- **Só comanda aberta.** Comanda fechada → 409 `ORDER_CLOSED`. Venda concluída é assunto do estorno, que ainda não existe.
- **Idempotente:** cancelar de novo uma comanda já cancelada devolve 200 com o **cancelamento original** (mesmo instante, responsável e motivo). Um novo `reason` é ignorado. Comanda cancelada nunca volta a `OPEN`.
- **Proteção financeira:**
  - pagamento `CONFIRMED` (dinheiro ou Tap conciliado) → 409 `ORDER_HAS_CONFIRMED_PAYMENTS`;
  - tentativa `PENDING` ou `DEVICE_REPORTED` → 409 `ORDER_HAS_PENDING_PAYMENTS`. Conclua, recuse ou cancele a tentativa antes ([seção 8](#8-infinitepay-tap));
  - tentativas `REJECTED` e `CANCELED` são terminais e não impedem o cancelamento.
- **Nada é estornado nem apagado:** itens, pagamentos e tentativas continuam registrados. A Stripe e a InfinitePay não são chamadas.
- **Atomicidade:** a comanda é travada durante o cancelamento, com o mesmo lock do fechamento e de todos os pagamentos. Uma confirmação de pagamento simultânea ou acontece antes, e então o cancelamento é recusado, ou depois, e então ela recebe 409 `ORDER_NOT_OPEN`. Uma comanda nunca fica paga e cancelada.
- **Registro:** grava `canceledAt` (UTC), quem cancelou e o motivo (V12), além de subtotal, percentual, taxa e total do momento. O resumo financeiro e o histórico mostram esses valores, com `balanceDue` 0.
- **Mesa e cartão:** ficam livres na hora, como no fechamento. A ocupação só considera comandas `OPEN`. O cartão continua cadastrado e ativo, e a comanda cancelada mantém a referência à mesa e ao cartão. Um novo `POST /order/items` com o mesmo cartão e a mesma mesa abre uma **comanda nova**.

**Depois do cancelamento, nenhuma rota altera a comanda:**

| Operação | Resposta |
|---|---|
| incluir itens (`POST /order/items`) | não encontra comanda aberta e abre uma **nova** |
| remover item | 409 `CONFLICT` |
| fechar | 409 `CONFLICT` |
| dinheiro, Tap (início, confirmação, recusa, cancelamento) | 409 `ORDER_NOT_OPEN` |
| dispensa da taxa | 409 `ORDER_NOT_OPEN` |
| alterar a taxa do estabelecimento | não afeta a comanda cancelada |
| retorno tardio do app InfinitePay de uma tentativa cancelada | registrado como incidente `LATE`, sem alterar a comanda nem o pagamento |

| Erro | Quando |
|---|---|
| 400 `VALIDATION_ERROR` | `reason` com mais de 255 caracteres |
| 400 `BAD_REQUEST` | JSON malformado ou `orderId` que não é UUID |
| 400 `ESTABLISHMENT_CONTEXT_REQUIRED` / `INVALID_ESTABLISHMENT_ID` | contexto ([seção 4.3](#43-resolução-nas-rotas-com-header)) |
| 401 | token ausente, inválido ou expirado |
| 403 `MEMBERSHIP_REQUIRED` / `PERMISSION_DENIED` | sem vínculo com o estabelecimento do header / vínculo sem papel OWNER ou WAITER |
| 404 `NOT_FOUND` | comanda inexistente ou de outro estabelecimento |
| 409 `ORDER_CLOSED` | comanda fechada |
| 409 `ORDER_HAS_CONFIRMED_PAYMENTS` | há pagamento confirmado |
| 409 `ORDER_HAS_PENDING_PAYMENTS` | há tentativa Tap em andamento |

Não exige assinatura operacional: cancelar continua possível em `RESTRICTED`, como fechar.

### 6.5 Histórico de pedidos — `GET /order/history` (OWNER e WAITER, Ctx)

Lista as comandas do estabelecimento do contexto ([seção 4](#4-contexto-do-estabelecimento)), da mais recente para a mais antiga. O estabelecimento vem **só** do header `X-Establishment-Id` (ou do vínculo único): não há parâmetro de estabelecimento. Um id de outro estabelecimento no header responde 403 `MEMBERSHIP_REQUIRED`, sem consultar nada.

| Parâmetro (query) | Tipo | Padrão | Regra |
|---|---|---|---|
| `startDate` | `yyyy-MM-dd` | sem limite | Primeiro dia de **criação** do pedido, inclusivo |
| `endDate` | `yyyy-MM-dd` | sem limite | Último dia de criação, inclusivo (vai até 23:59:59.999…) |
| `status` | `OPEN`, `CLOSED`, `CANCELED` | todos | Um ou vários: `status=CLOSED,CANCELED` ou `status=CLOSED&status=CANCELED` |
| `page` | inteiro | `0` | Página, a partir de 0 |
| `size` | inteiro | `20` | De 1 a 100 |

- **Período:** sempre pela data de criação (`createdAt`), no relógio do servidor (`LocalDateTime` sem fuso). Datas aceitas: de `1970-01-01` a `9999-12-30`.
- **Ordem:** `createdAt` decrescente; pedidos criados no mesmo instante são desempatados pelo id, então a ordem não muda entre páginas.
- **Paginação no banco:** só a página pedida é lida. Uma página além do fim volta com `content` vazio e o `totalElements` real.
- **Valores:** calculados pelo servidor com as mesmas regras do resumo financeiro ([seção 7.2](#72-semântica-e-cálculo-dos-campos)). Na comanda fechada, os valores gravados no fechamento; na aberta, preço congelado dos itens e o percentual gravado na comanda. Para cobrar, continue usando `GET /order/{orderId}/payments`.
- **WAITER e OWNER** recebem os mesmos campos: só totais, nenhum detalhe de pagamento.
- `cardCode` é `null` em pedidos antigos, anteriores à V2, que não tinham cartão gravado.
- `legacyUntracked: true`: comanda encerrada antes do módulo de pagamentos, com `balanceDue` 0.
- Comanda `CANCELED`: `balanceDue` 0, valores gravados no cancelamento e os campos `canceledAt`, `canceledByName` e `cancelReason` preenchidos (nas demais comandas, `null`).
- Estornos (V13): `refundedAmount` (devolvido), `pendingRefundAmount` (solicitado, ainda não devolvido) e `netPaidAmount` (`paidAmount − refundedAmount`). `paidAmount` continua sendo o recebido; a comanda estornada continua `CLOSED`.

Exemplo: `GET /order/history?startDate=2026-11-01&endDate=2026-11-30&status=CLOSED&page=0&size=20`

```json
{
  "content": [
    {
      "orderId": "00000000-0000-4000-8000-000000000101",
      "status": "CLOSED",
      "tableNumber": 3,
      "cardCode": "04A1B2C3",
      "createdAt": "2026-11-28T14:31:00.123",
      "closedAt": "2026-11-28T15:10:42.987",
      "subtotalAmount": 25.00,
      "serviceFeePercentage": 10.00,
      "serviceFeeWaived": false,
      "serviceFeeAmount": 2.50,
      "totalAmount": 27.50,
      "paidAmount": 27.50,
      "pendingAmount": 0.00,
      "balanceDue": 0.00,
      "legacyUntracked": false,
      "canceledAt": null,
      "canceledByName": null,
      "cancelReason": null,
      "refundedAmount": 0.00,
      "pendingRefundAmount": 0.00,
      "netPaidAmount": 27.50
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1,
  "hasNext": false
}
```

| Erro | Quando |
|---|---|
| 400 `INVALID_DATE_RANGE` | `startDate` posterior a `endDate`, ou data fora de `1970-01-01`…`9999-12-30` |
| 400 `INVALID_PAGINATION` | `page` < 0, ou `size` fora de 1…100 |
| 400 `BAD_REQUEST` | data, `status`, `page` ou `size` em formato inválido (ex.: `28/11/2026`, `2026-02-30`, `status=PAID`) |
| 400 `ESTABLISHMENT_CONTEXT_REQUIRED` / `INVALID_ESTABLISHMENT_ID` | vários vínculos sem header / header que não é UUID ([seção 4.3](#43-resolução-nas-rotas-com-header)) |
| 401 | token ausente, inválido ou expirado |
| 403 `MEMBERSHIP_REQUIRED` | sem vínculo com o estabelecimento do header (inclusive trocar o id para outro estabelecimento) |
| 403 `PERMISSION_DENIED` | vínculo sem papel OWNER ou WAITER |

Não exige assinatura operacional: é uma consulta e continua disponível em `RESTRICTED`.

---

## 7. Contratos financeiros

Detalhes adicionais em [payments-api.md](payments-api.md). O Mobile **exibe** os valores do servidor; não recalcula saldo, taxa ou troco como fonte de verdade.

### 7.1 Resumo financeiro — `GET /order/{orderId}/payments` (OWNER, WAITER, Ctx)

```json
{
  "orderId": "00000000-0000-4000-8000-000000000101", "status": "OPEN",
  "subtotal": 25.00, "serviceFeePercentage": 10.00, "serviceFeeWaived": false,
  "serviceFeeAmount": 2.50, "total": 27.50,
  "paidAmount": 10.00, "pendingAmount": 17.50,
  "balanceDue": 17.50, "availableToPay": 0.00,
  "canClose": false, "legacyUntracked": false,
  "payments": [ { "...": "OrderPaymentResponse" } ]
}
```

- Disponível também para comandas fechadas (com os valores do fechamento).
- O WAITER recebe os mesmos totais, mas `payments` traz **só os pagamentos em dinheiro**. Nenhum dado do InfiniteTap chega ao WAITER.
- Comanda de outro estabelecimento ou inexistente → 404.

### 7.2 Semântica e cálculo dos campos

Todos os valores monetários são arredondados para 2 casas com `HALF_UP`.

| Campo | Cálculo no Backend |
|---|---|
| `subtotal` | soma de `preço congelado × quantidade` de todos os itens da comanda |
| `serviceFeePercentage` | o percentual **gravado na comanda** (snapshot na abertura da configuração do estabelecimento, [seção 5.7](#57-taxa-de-serviço--establishmentsestablishmentidservice-fee)). Comanda aberta antes do snapshot e ainda sem percentual gravado: a configuração atual (ausente = 0), até ser congelada no primeiro pagamento, no fechamento ou na próxima alteração da taxa |
| `serviceFeeWaived` | `true` se o OWNER dispensou a taxa desta comanda |
| `serviceFeeAmount` | `0` se dispensada; senão `subtotal × serviceFeePercentage / 100`, arredondado para 2 casas |
| `total` | `subtotal + serviceFeeAmount` |
| `paidAmount` | soma dos pagamentos `CONFIRMED` |
| `pendingAmount` | soma dos pagamentos `PENDING` e `DEVICE_REPORTED` (valor **reservado**) |
| `balanceDue` | `total − paidAmount`; `0` quando `legacyUntracked` ou com a comanda `CANCELED` |
| `availableToPay` | `total − paidAmount − pendingAmount` com a comanda aberta; `0` com ela fechada. É o máximo aceito por um novo pagamento |
| `canClose` | `true` só se a comanda está aberta, `pendingAmount = 0` e `balanceDue = 0` |
| `legacyUntracked` | `true` para comanda fechada antes do módulo de pagamentos (fechada, sem pagamentos e sem percentual congelado). Nesse caso `balanceDue` é 0 e a lista vem vazia |
| `refundedAmount` | soma dos estornos `CONFIRMED`: valor **efetivamente devolvido** ([seção 7.9](#79-estornos-owner-ctx)). `paidAmount` continua sendo o valor **recebido** |
| `pendingRefundAmount` | soma dos estornos `PENDING`: solicitados e **ainda não devolvidos**. Não é pagamento pendente (`pendingAmount`) |
| `netPaidAmount` | `paidAmount − refundedAmount`: valor líquido recebido |
| `refundableAmount` | `paidAmount − refundedAmount − pendingRefundAmount`: quanto ainda pode ser estornado |

- Comanda **fechada**: subtotal, percentual, taxa e total são os valores **gravados no fechamento**, não recalculados.
- Comanda **aberta**: os valores são recalculados a cada consulta, e por isso mudam quando itens são incluídos ou removidos ou quando a taxa é dispensada.
- Mudar a taxa do estabelecimento não afeta nenhuma comanda existente, aberta ou fechada: só as abertas depois da mudança usam o novo percentual.

### 7.3 Pagamento em dinheiro — `POST /order/{orderId}/payments/cash` (OWNER, WAITER, Ctx)

```json
{ "amount": 10.00, "receivedAmount": 20.00, "clientRequestId": "00000000-0000-4000-8000-0000000009a1" }
```

| Campo | Regras |
|---|---|
| `amount` | opcional; > 0, até 2 casas. Ausente = todo o `availableToPay` |
| `receivedAmount` | obrigatório; > 0, até 2 casas; precisa ser ≥ `amount` |
| `clientRequestId` | opcional (UUID), chave de idempotência |

- O pagamento nasce **`CONFIRMED`** (dinheiro não passa por conciliação). Troco: `changeAmount = receivedAmount − amount`, gravado no pagamento.
- Resposta: **201** com o resumo financeiro atualizado; **200** com o resumo quando é repetição do mesmo `clientRequestId`, sem criar outro pagamento.
- Erros: 400 `VALIDATION_ERROR`, `CASH_RECEIVED_INSUFFICIENT`; 409 `PAYMENT_EXCEEDS_BALANCE` (acima do disponível), `NOTHING_TO_PAY` (disponível zero), `ORDER_NOT_OPEN`, `IDEMPOTENCY_KEY_REUSED`.
- Pagamento em dinheiro **não exige** assinatura operacional.

### 7.4 Pagamento total, parcial, misto e reservas

- **Total:** um pagamento com `amount` = `availableToPay` (ou sem `amount`).
- **Parcial:** vários pagamentos com `amount` menor; cada um precisa caber no `availableToPay` do momento.
- **Misto:** dinheiro e InfiniteTap na mesma comanda, em qualquer ordem. Uma tentativa Tap `PENDING` ou `DEVICE_REPORTED` **reserva** o valor e reduz o `availableToPay`, o que impede cobrar duas vezes o mesmo valor.
- **Reserva liberada:** `REJECTED` ou `CANCELED` devolvem o valor ao `availableToPay`.
- **Troco:** só no dinheiro (`changeAmount`). O troco não entra no `paidAmount`: entra só o `amount`.

### 7.5 Idempotência com `clientRequestId`

- Gere um UUID **por intenção de pagamento** (por exemplo, ao abrir a tela de confirmação) e reutilize-o nas novas tentativas da mesma intenção (timeout, queda de rede). Gere um novo para um novo pagamento.
- Mesma chave e mesmos dados → devolve o pagamento original (200; no Tap, `created: false`).
- Mesma chave com dados diferentes → 409 `IDEMPOTENCY_KEY_REUSED`, sem novo pagamento.
- Sem `clientRequestId`, cada chamada cria um pagamento.

### 7.6 Fechamento — `POST /order/close/{orderId}` (OWNER, WAITER, Ctx)

- Só fecha com `canClose: true`: pagamentos `CONFIRMED` somando exatamente o total e nenhuma reserva.
- Congela subtotal, percentual, taxa e total e grava `closedAt`. A mesa e o cartão ficam livres.
- Resposta **204** sem corpo.
- Erros: 409 `BALANCE_DUE` (saldo ou reserva pendente; a mensagem traz os valores); 409 `CONFLICT` se a comanda já não estiver aberta; 404.
- **Fechar não registra pagamento.** O Mobile registra os pagamentos antes, confere `canClose` no resumo e só então fecha.
- Fechar **não exige** assinatura operacional.

### 7.7 Dispensa da taxa — `PUT /order/{orderId}/service-fee-waiver` (OWNER, Ctx)

- Body `{ "waived": true }` dispensa; `{ "waived": false }` restaura. `waived` é obrigatório.
- Resposta 200 com o resumo recalculado. Auditado (`SERVICE_FEE_WAIVED` / `SERVICE_FEE_RESTORED`).
- Erros: 403 WAITER; 409 `PAYMENTS_EXCEED_TOTAL` (o novo total ficaria abaixo do pago + reservado), `ORDER_NOT_OPEN`.

### 7.8 Objeto de pagamento (`OrderPaymentResponse`)

Vem em `payments[]` do resumo e em `GET /order/{orderId}/payments/{paymentId}` (só OWNER):

```json
{
  "id": "…", "method": "INFINITEPAY_TAP", "provider": "INFINITEPAY", "status": "DEVICE_REPORTED",
  "amount": 17.50, "receivedAmount": null, "changeAmount": null,
  "transactionNsu": "…", "authorizationCode": "A1B2",
  "createdByName": "Ana Exemplo", "createdAt": "2026-11-28T17:31:36.123Z",
  "confirmedAt": null, "rejectedAt": null, "rejectionReason": null,
  "tapPaymentMethod": "CREDIT", "installments": 3, "reportedOrderId": "…", "cardBrand": "visa",
  "deviceUserId": "…", "deviceAccessId": "…", "merchantHandle": "meu_bar",
  "merchantDocumentMasked": "**********0144", "deviceWarning": null,
  "sentHandle": "meu_bar", "sentDocNumberMasked": "**********0144",
  "handleMatches": true, "documentMatches": true,
  "deviceIncidents": [],
  "refundedAmount": 0.00, "pendingRefundAmount": 0.00, "refundableAmount": 0.00
}
```

- Dinheiro: `method: "CASH"`, `provider: "MANUAL"`, `status: "CONFIRMED"`, `receivedAmount` e `changeAmount` preenchidos e os campos do Tap `null`.
- `rejectionReason`: motivo informado na recusa ou no cancelamento.
- `refundedAmount`, `pendingRefundAmount` e `refundableAmount` (V13): estornos deste pagamento. `amount` nunca muda; `refundableAmount` é 0 se o pagamento não está `CONFIRMED`.

### 7.9 Estornos (OWNER, Ctx)

Estorno total ou parcial de um pagamento `CONFIRMED` de uma comanda **fechada**. Somente OWNER; WAITER recebe 403 em todas as rotas, mas continua vendo os totais no resumo financeiro.

**Fluxo manual, sem integração com o provedor.** O CardOrder **não executa** o estorno:
- **Dinheiro:** o OWNER devolve o valor em mãos.
- **InfinitePay Tap:** o estorno é feito pelo lojista no app ou no suporte da InfinitePay. A integração do Tap é só o deep link de cobrança, sem chave de API, e não há rota de estorno documentada para ela. O Backend nunca chama a InfinitePay.

Por isso todo estorno nasce `PENDING` e só vira `CONFIRMED` quando o OWNER confirma que o valor foi devolvido. **Estorno pendente nunca é dinheiro devolvido.**

| Status | Significado | Conta como devolvido? | Reserva o valor? |
|---|---|---|---|
| `PENDING` | solicitado, aguardando a devolução | não | sim |
| `CONFIRMED` | o OWNER confirmou a devolução | **sim** | — |
| `FAILED` | o estorno não foi realizado (motivo obrigatório) | não | não (libera) |
| `CANCELED` | o OWNER desistiu da solicitação | não | não (libera) |

**Rotas**

| Rota | Corpo | Sucesso |
|---|---|---|
| `POST /order/{orderId}/payments/{paymentId}/refunds` | `{ "amount": 10.00, "reason": "texto", "clientRequestId": "uuid" }` | 201 `Refund` novo; 200 se repetir o mesmo `clientRequestId` |
| `GET /order/{orderId}/payments/{paymentId}/refunds` | — | 200 `Refund[]` do pagamento |
| `GET /order/{orderId}/refunds` | — | 200 `Refund[]` da comanda |
| `POST /order/{orderId}/refunds/{refundId}/confirm` | `{ "providerReference": "texto" }` (opcional) | 200 `Refund` `CONFIRMED` |
| `POST /order/{orderId}/refunds/{refundId}/fail` | `{ "reason": "texto" }` (obrigatório) | 200 `Refund` `FAILED` |
| `POST /order/{orderId}/refunds/{refundId}/cancel` | `{ "reason": "texto" }` (opcional) | 200 `Refund` `CANCELED` |

- `amount`: maior que zero, até 2 casas. Ausente = todo o valor ainda estornável.
- `reason`: obrigatório na solicitação, até 255 caracteres.
- `providerReference`: referência do estorno no provedor, por exemplo o identificador exibido no app InfinitePay, até 100 caracteres. **Não é conferida** com o provedor; serve para conciliação.

**Resposta (`Refund`)**

```json
{
  "id": "00000000-0000-4000-8000-0000000000f1",
  "orderId": "00000000-0000-4000-8000-000000000101",
  "paymentId": "00000000-0000-4000-8000-0000000000a1",
  "paymentMethod": "INFINITEPAY_TAP",
  "amount": 10.00,
  "status": "PENDING",
  "reason": "Cliente devolveu o produto",
  "requiresExternalConfirmation": true,
  "settlementMode": "MANUAL_INFINITEPAY",
  "moneyReturned": false,
  "requestedAt": "2026-11-29T18:02:11.123456Z",
  "requestedByUserId": "00000000-0000-4000-8000-000000000001",
  "requestedByName": "Ana Souza",
  "confirmedAt": null, "confirmedByUserId": null, "confirmedByName": null,
  "providerReference": null,
  "resolvedAt": null, "resolvedByName": null, "failureReason": null
}
```

- `requiresExternalConfirmation`: sempre `true`, porque o estorno precisa ser feito fora do CardOrder.
- `settlementMode`: `MANUAL_CASH` (devolver em dinheiro) ou `MANUAL_INFINITEPAY` (estornar no app InfinitePay).
- `moneyReturned`: `true` **somente** com `status: "CONFIRMED"`. O Mobile não deve mostrar estorno pendente como valor devolvido.
- `failureReason`: motivo de `FAILED` ou `CANCELED`.

**Regras**
- Só pagamento `CONFIRMED`, de comanda `CLOSED`. `PENDING`, `DEVICE_REPORTED`, `REJECTED` e `CANCELED` → 409 `REFUND_PAYMENT_NOT_CONFIRMED`. Comanda aberta ou cancelada → 409 `REFUND_ORDER_NOT_CLOSED`.
- Vários estornos parciais são permitidos, mas `CONFIRMED + PENDING` nunca passa do `amount` do pagamento. Acima do estornável → 409 `REFUND_EXCEEDS_AVAILABLE`; já estornado por inteiro → 409 `NOTHING_TO_REFUND`.
- Uma solicitação `PENDING` por pagamento de cada vez → 409 `REFUND_PENDING_EXISTS`. O banco também garante isso.
- Encerramento: só `PENDING` pode ser confirmado, falhar ou ser cancelado. Repetir a mesma operação num estorno que já está nesse estado devolve o estado atual (idempotente). Outra transição → 409 `REFUND_NOT_PENDING`.
- **Nada é apagado nem reescrito:** o pagamento original (valor, status, troco, NSU) e a comanda (status `CLOSED`, totais) não mudam. Os estornos ficam registrados com quem solicitou e quando, quem confirmou ou encerrou e quando, e o motivo.
- Atomicidade: toda operação trava a comanda, com o mesmo lock dos pagamentos. Solicitações e confirmações simultâneas nunca reservam ou devolvem mais do que foi pago.
- Não exige assinatura operacional: estornar continua possível em `RESTRICTED`.

| Erro | Quando |
|---|---|
| 400 `VALIDATION_ERROR` | `amount` ≤ 0 ou com mais de 2 casas; `reason` ausente ou em branco; `fail` sem motivo |
| 400 `BAD_REQUEST` | JSON malformado, valor não numérico ou id que não é UUID |
| 403 `PERMISSION_DENIED` / `MEMBERSHIP_REQUIRED` | WAITER ou outro papel / sem vínculo com o estabelecimento do header |
| 404 `NOT_FOUND` | comanda, pagamento ou estorno inexistente ou de outro estabelecimento |
| 409 `REFUND_ORDER_NOT_CLOSED` | comanda não está fechada |
| 409 `REFUND_PAYMENT_NOT_CONFIRMED` | pagamento não está `CONFIRMED` |
| 409 `REFUND_PENDING_EXISTS` | já há estorno pendente deste pagamento |
| 409 `REFUND_EXCEEDS_AVAILABLE` | valor acima do estornável |
| 409 `NOTHING_TO_REFUND` | pagamento já estornado por inteiro |
| 409 `REFUND_NOT_PENDING` | confirmar, falhar ou cancelar um estorno já encerrado em outro estado |
| 409 `IDEMPOTENCY_KEY_REUSED` | mesmo `clientRequestId` com outro pagamento ou outro valor |

**Efeito no resumo e no histórico:** `paidAmount` continua sendo o recebido. Os campos `refundedAmount`, `pendingRefundAmount`, `netPaidAmount` e `refundableAmount` ([seção 7.2](#72-semântica-e-cálculo-dos-campos)) mostram o estorno. `balanceDue` e o status da comanda não mudam: uma comanda fechada e estornada continua `CLOSED`. No Dashboard, estornos `CONFIRMED` reduzem o `netRevenue`, e `revenue` continua bruto ([seção 10](#10-dashboard)).

---

## 8. InfinitePay Tap

Fluxo completo e regras detalhadas em [payments-api.md](payments-api.md#infinitetap). **Todo o InfiniteTap é exclusivo do OWNER** (WAITER → 403).

### 8.1 Princípio

> O retorno do aplicativo InfinitePay **não confirma** o pagamento. O Backend não tem webhook, consulta remota nem confirmação automática da InfinitePay. No fluxo atual, **somente a conciliação manual do OWNER** (`confirm`) quita o valor.

### 8.2 Estados

| Estado | Significado | Reserva saldo? | Quita? |
|---|---|---|---|
| `PENDING` | tentativa iniciada; o app InfinitePay pode ter sido aberto | sim | não |
| `DEVICE_REPORTED` | o app InfinitePay devolveu dados (sucesso ou erro); aguarda conciliação | sim | não |
| `CONFIRMED` | OWNER conferiu no extrato e confirmou | — | **sim** |
| `REJECTED` | OWNER recusou (o valor não entrou) | não (libera) | não |
| `CANCELED` | desistência antes do retorno do app | não (libera) | não |

| De | Para | Rota (OWNER) |
|---|---|---|
| — | `PENDING` | `start` |
| `PENDING` | `DEVICE_REPORTED` | `device-report` |
| `PENDING` | `CANCELED` | `cancel` |
| `PENDING` ou `DEVICE_REPORTED` | `REJECTED` | `reject` |
| `DEVICE_REPORTED` | `CONFIRMED` | `confirm` |

`CONFIRMED`, `REJECTED` e `CANCELED` são finais: não existe estorno nem reabertura.

### 8.3 Configuração da conta por estabelecimento (OWNER)

Base: `/establishments/{establishmentId}/infinitepay-config`.

| Método | Corpo | Resposta | Erros |
|---|---|---|---|
| `GET` | — | 200 `InfinitePayConfigResponse` | 404 `INFINITEPAY_NOT_CONFIGURED`; 403 |
| `PUT` | `{ "handle": "meu_bar", "docNumber": "00.000.000/0000-00" }` | 200 (criada ou atualizada) | 400 `VALIDATION_ERROR`, `INFINITEPAY_INVALID_DOC_NUMBER`; 409 `INFINITEPAY_CONFIG_CONFLICT`; 503 `DOCUMENT_ENCRYPTION_UNAVAILABLE`; 403 |
| `DELETE` | — | 204 (desativa; a linha fica no histórico) | 404 `INFINITEPAY_NOT_CONFIGURED`; 403 |

- `handle`: obrigatório, máx. 100, só `[A-Za-z0-9_.-]`.
- `docNumber`: obrigatório, máx. 20, só dígitos e `./-`; depois de remover a pontuação, precisa ter 11 (CPF) ou 14 (CNPJ) dígitos.
- O documento é guardado criptografado (AES-256-GCM, chave fora do banco) e sempre devolvido mascarado (`docNumberMasked`, 4 últimos dígitos).
- No máximo uma configuração ativa por estabelecimento.

```json
{ "id": "…", "establishmentId": "…", "handle": "meu_bar", "docNumberMasked": "**********0144",
  "active": true, "updatedByName": "Ana Exemplo", "createdAt": "…Z", "updatedAt": "…Z" }
```

### 8.4 Início — `POST /order/{orderId}/payments/infinitepay-tap/start`

```json
{ "paymentMethod": "CREDIT", "installments": 3, "amount": 27.50, "clientRequestId": "uuid opcional" }
```

| Campo | Regras | Erro |
|---|---|---|
| `paymentMethod` | obrigatório: `CREDIT` ou `DEBIT` | 400 `TAP_PAYMENT_METHOD_REQUIRED` |
| `installments` | crédito: obrigatório, de 1 a 12, cada parcela ≥ R$ 1,00; débito: não enviar | 400 `TAP_INSTALLMENTS_INVALID` |
| `amount` | opcional; > 0, até 2 casas; mínimo R$ 1,00; ausente = `availableToPay` | 400 `TAP_AMOUNT_BELOW_MINIMUM`; 409 `PAYMENT_EXCEEDS_BALANCE`, `NOTHING_TO_PAY` |
| `clientRequestId` | opcional, idempotência ([7.5](#75-idempotência-com-clientrequestid)) | 409 `IDEMPOTENCY_KEY_REUSED` |

Outros erros: 409 `INFINITEPAY_NOT_CONFIGURED` (sem conta ativa), `ORDER_NOT_OPEN`; 503 `DOCUMENT_ENCRYPTION_UNAVAILABLE`. Nenhuma regra violada cria pagamento, reserva ou evento de auditoria.

Resposta **201** (**200** em repetição, com `created: false`) — `TapStartResponse`:

```json
{
  "paymentId": "8b1c…", "orderId": "…", "status": "PENDING",
  "amount": 27.50, "amountInCents": 2750, "reference": "8b1c…",
  "paymentMethod": "credit", "installments": 3,
  "handle": "meu_bar", "docNumber": "27346981000144",
  "created": true, "summary": { "...": "OrderFinancialSummaryResponse" }
}
```

- `reference` identifica **esta tentativa** e vai no `order_id` do deep link.
- `handle` e `docNumber` são a conta do estabelecimento no momento do início (snapshot). `docNumber` vem **completo** (só dígitos) porque o deep link exige; é a única resposta com o documento completo. Use-o só para montar o deep link e **não o guarde**.

### 8.5 Deep link (montado pelo Mobile)

Conforme a [documentação oficial](https://www.infinitepay.io/checkout-tap):

```
infinitepaydash://infinitetap-app?amount={amountInCents}&payment_method={paymentMethod}
  &installments={installments, só no crédito}&order_id={reference}
  &result_url={deep link do app}&app_client_referrer={nome fixo do app}
  &handle={handle}&doc_number={docNumber}&af_force_deeplink=true (iOS)
```

`result_url`, `app_client_referrer` e `af_force_deeplink` pertencem ao app e não vêm do Backend. Guarde `orderId` e `paymentId` da tentativa para usar no retorno.

### 8.6 Retorno do dispositivo — `POST /order/{orderId}/payments/{paymentId}/device-report`

Repasse os parâmetros recebidos na `result_url`, **tanto no sucesso quanto no erro**:

| Parâmetro da `result_url` | Campo do body | Regras |
|---|---|---|
| `order_id` | `orderId` | obrigatório; precisa ser exatamente a `reference`; máx. 100 |
| `nsu` / NSU da transação | `transactionNsu` | máx. 100 |
| código de autorização | `authorizationCode` | máx. 100 |
| bandeira | `cardBrand` | máx. 40 |
| `user_id` | `userId` | máx. 100 |
| `access_id` | `accessId` | máx. 100 |
| `handle` | `handle` | máx. 100 |
| documento do recebedor | `merchantDocument` | máx. 32, só dígitos e `./-` |
| aviso/erro | `warning` | máx. 255 |

PRECISA VALIDAR: os nomes exatos dos parâmetros da `result_url` em um dispositivo real (a coluna da esquerda segue a documentação oficial; o lado do Backend está confirmado).

- Resultado: `DEVICE_REPORTED`. **Não confirma**, com ou sem `warning`. Resposta 200 com o resumo.
- `orderId` ausente ou diferente da `reference` → 422 `TAP_ORDER_ID_MISMATCH` (auditado); o pagamento continua `PENDING`, com a reserva.
- Retorno idêntico repetido (mesmo `orderId` e NSU) em `DEVICE_REPORTED` ou `CONFIRMED` → 200, sem novo registro.
- **Divergente** (NSU diferente do registrado) → 409 `TAP_DEVICE_REPORT_DIVERGENT`. **Tardio** (depois de `CANCELED` ou `REJECTED`, mesmo com a comanda fechada) → 409 `TAP_DEVICE_REPORT_LATE`. Os dois viram **incidentes** (`deviceIncidents`, com auditoria própria) e não alteram pagamento, reserva nem saldo.
- Com `merchantDocument` e o servidor sem chave de criptografia → 503 `DOCUMENT_ENCRYPTION_UNAVAILABLE`.

### 8.7 Conciliação (OWNER)

| Rota | Efeito | Erros |
|---|---|---|
| `GET /order/{orderId}/payments/{paymentId}` | detalhe: NSU, autorização, metadados devolvidos, conta enviada (`sentHandle`, `sentDocNumberMasked`), `handleMatches`, `documentMatches`, `deviceIncidents` | 404 |
| `POST …/{paymentId}/confirm` | só de `DEVICE_REPORTED` → `CONFIRMED` (quita) | 409 `TAP_DEVICE_REPORT_REQUIRED` (ainda `PENDING`), `PAYMENT_NOT_PENDING`, `ORDER_NOT_OPEN` |
| `POST …/{paymentId}/reject` `{ "reason"? }` (máx. 255) | `PENDING` ou `DEVICE_REPORTED` → `REJECTED`; libera a reserva | 409 `PAYMENT_NOT_PENDING`, `ORDER_NOT_OPEN` |
| `POST …/{paymentId}/cancel` `{ "reason"? }` | só de `PENDING` → `CANCELED`; libera a reserva | 409 `TAP_CANCEL_NOT_ALLOWED` (já houve retorno: confirme ou recuse), `PAYMENT_NOT_PENDING`, `ORDER_NOT_OPEN` |

- `handleMatches` e `documentMatches` comparam a conta enviada com a devolvida pelo app (`null` quando falta um dos lados). São **informativos**: nada é aprovado automaticamente.
- Antes de confirmar, o OWNER confere o NSU no extrato do InfinitePay.
- Todas as respostas mostram documentos **mascarados** (4 últimos dígitos), exceto o `docNumber` do início.

### 8.8 Incidentes e auditoria

- `order_audit_events` registra cada etapa do Tap (início, retorno, confirmação, recusa, cancelamento), os retornos recusados, tardios e divergentes, a remoção de itens e a dispensa e restauração da taxa.
- Não há rota de leitura da auditoria. Os incidentes do Tap aparecem em `deviceIncidents` do detalhe do pagamento (`TapDeviceIncidentResponse`).

### 8.9 Rota antiga

`POST /order/{orderId}/payments/infinitepay-tap` responde sempre 410 `TAP_LEGACY_ROUTE_REMOVED`. Não use.

---

## 9. Assinaturas e Stripe

### 9.1 Estado da assinatura

A assinatura pertence ao **estabelecimento** e aparece no `/me`, em `establishments[].subscription` (e em `pendingSubscription` antes do primeiro estabelecimento).

| `access` | Quando | Efeito |
|---|---|---|
| `OPERATIONAL` | Stripe `active` ou `trialing` | tudo liberado |
| `GRACE` | Stripe `past_due` há menos de **7 dias**; `graceEndsAt` = fim da carência | tudo liberado; o Mobile deve avisar e oferecer o portal |
| `RESTRICTED` | qualquer outro status, sem assinatura (`stripeStatus: "none"`) ou migrada sem sincronização (`"unverified"`) | operações bloqueadas (abaixo) |

**Bloqueado em `RESTRICTED`** (403 `SUBSCRIPTION_INACTIVE`): abrir comanda (`POST /order/by-card/{cardCode}`), incluir itens (`POST /order/items`), criar, alterar e desativar produtos, mesas e cartões, e alterar a taxa de serviço (`PUT /establishments/{establishmentId}/service-fee`).

**Liberado em `RESTRICTED`:** todas as consultas, dashboard, resumo financeiro, pagamentos (dinheiro e InfiniteTap), dispensa de taxa, remoção de item, fechamento de comanda, solicitações de entrada, configuração InfinitePay, alteração do estabelecimento e a própria cobrança (checkout, portal, sync). Assim, comandas já abertas podem ser recebidas e fechadas.

### 9.2 `POST /stripe/checkout` (autenticado)

```json
{ "plan": "MONTHLY", "establishmentId": "00000000-0000-4000-8000-0000000000a1" }
```

| Campo | Regras |
|---|---|
| `plan` | código do plano na lista permitida do servidor (`STRIPE_PLANS`). PRECISA VALIDAR quais códigos existem em cada ambiente |
| `priceId` | contrato antigo; aceito só se estiver na lista permitida |
| `establishmentId` | com ele: exige OWNER desse estabelecimento. Sem ele: usa o único estabelecimento OWNER do usuário; com vários → 400 `ESTABLISHMENT_CONTEXT_REQUIRED`; com nenhum, a assinatura nasce **pendente** (`pendingSubscription`) |

- Resposta 200 `{ "url": "https://checkout.stripe.com/..." }`: abra no navegador.
- Retorno ao app: `cardorder://success` ou `cardorder://cancel`. **O deep link de retorno não confirma a assinatura.** O estado só muda quando o webhook da Stripe chega; consulte o `/me` (ou o sync).
- Erros: 400 `PLAN_NOT_ALLOWED`, `ESTABLISHMENT_CONTEXT_REQUIRED`; 403 não OWNER do estabelecimento informado; 409 `SUBSCRIPTION_ALREADY_ACTIVE` (já operacional), `STRIPE_CUSTOMER_MISSING`.

### 9.3 `POST /stripe/portal` (autenticado)

Resposta 200 `{ "url" }` do portal do cliente (retorno `cardorder://(tabs)`). Erros: 409 `STRIPE_CUSTOMER_MISSING`; 502 `STRIPE_UNAVAILABLE`.

### 9.4 `POST /establishments/{establishmentId}/subscription/sync` (OWNER)

Reconsulta a Stripe e devolve `{ "access", "stripeStatus", "graceEndsAt", "currentPeriodEnd" }`. Use depois de voltar do checkout ou do portal. Erros: 404 `SUBSCRIPTION_NOT_FOUND`; 502 `STRIPE_UNAVAILABLE`; 403.

### 9.5 Como o Mobile exibe a assinatura

1. Leia `subscription` do estabelecimento **ativo** no `/me`.
2. `GRACE`: banner com `graceEndsAt` e botão para o portal (só OWNER).
3. `RESTRICTED`: esconda ou desabilite abrir comanda, incluir itens e cadastros; mantenha consultas, cobrança e fechamento. Para o WAITER, mostre "procure o responsável".
4. Ao receber 403 `SUBSCRIPTION_INACTIVE`, recarregue o `/me`.

---

## 10. Dashboard

`GET /dashboard/establishment/{establishmentId}?period=7d` (OWNER; o estabelecimento precisa estar ativo, senão 403).

| Parâmetro | Valores |
|---|---|
| `period` | `today`, `7d` (padrão) ou `30d`; outro valor → 400 |

```json
{
  "revenue": 67.50, "completedOrders": 3, "averageTicket": 22.50,
  "salesByDay": [
    { "date": "2026-11-27", "revenue": 27.50, "netRevenue": 17.50 },
    { "date": "2026-11-28", "revenue": 40.00, "netRevenue": 40.00 }
  ],
  "topProducts": [ { "productId": "…", "name": "Cerveja", "quantity": 5, "revenue": 62.50 } ],
  "refundedAmount": 10.00, "pendingRefundAmount": 3.00, "netRevenue": 57.50
}
```

| Campo | Significado |
|---|---|
| `revenue` | soma do `totalAmount` **congelado** das comandas **fechadas** no período, pela data de **fechamento** (`closedAt`). Inclui a taxa efetivamente cobrada e respeita a dispensa |
| `completedOrders` | quantidade de comandas fechadas no período |
| `averageTicket` | `revenue / completedOrders`, 2 casas (0 sem comandas) |
| `salesByDay[]` | uma entrada por dia do período (`date` = `YYYY-MM-DD`), com 0 nos dias sem venda; `revenue` bruto e `netRevenue` líquido do dia |
| `topProducts[]` | até 5 produtos por quantidade vendida nas comandas fechadas do período; `revenue` = itens pelo preço congelado, **sem** a taxa; `productId` é string |
| `refundedAmount` | estornos `CONFIRMED` (dinheiro efetivamente devolvido) das comandas fechadas no período, qualquer que seja a data da confirmação |
| `pendingRefundAmount` | estornos `PENDING` dessas comandas. **Informativo**: ainda não devolvidos, não reduzem o líquido |
| `netRevenue` | `revenue − refundedAmount`: líquido recebido. Estornos `FAILED` e `CANCELED` não contam em nenhum campo |

- `today` = hoje; `7d` = hoje e os 6 dias anteriores; `30d` = hoje e os 29 anteriores.
- `revenue` é **venda finalizada**, não dinheiro recebido: comandas abertas, inclusive com pagamentos `PENDING`, `DEVICE_REPORTED` ou até `CONFIRMED`, não entram.
- `revenue`, `averageTicket`, `salesByDay[].revenue` e `topProducts[].revenue` são **brutos**, como antes: os campos existentes não mudaram. O líquido está nos campos `netRevenue`.
- Estorno reduz o líquido do período em que a **comanda foi fechada**, não do dia da devolução. Os totais da comanda e os pagamentos originais nunca são alterados.
- As datas usam o fuso do servidor. PRECISA VALIDAR o fuso em produção.

---

## 11. DTOs, tipos TypeScript e enums

### 11.1 Equivalência de tipos

| Java | TypeScript | Observação |
|---|---|---|
| `UUID` | `string` | |
| `BigDecimal` (dinheiro) | `number` | reais, 2 casas; para somar no Mobile (só exibição), use centavos inteiros ou uma biblioteca decimal |
| `BigDecimal` (percentual) | `number` | 0 a 100 |
| `Integer` / `long` | `number` | |
| `boolean` | `boolean` | nunca `null` |
| `Boolean` | `boolean \| null` | pode ser `null` em dados antigos |
| `String` | `string` (ou `string \| null` quando anulável) | |
| `LocalDateTime` | `string` | ISO sem fuso |
| `Instant` | `string` | ISO UTC com `Z` |
| `List<T>` | `T[]` | nunca `null` nas respostas listadas aqui |
| enum | união de strings | sensível a maiúsculas |

### 11.2 Interfaces TypeScript

Campos que o Mobile **envia** estão nos `*Request`. Todo o resto é calculado ou definido pelo Backend.

```ts
type UUID = string;
type Money = number;            // reais, 2 casas (BigDecimal)
type Percent = number;          // 0 a 100
type LocalDateTime = string;    // ISO-8601 sem fuso
type InstantUTC = string;       // ISO-8601 com Z

interface ApiError {
  status: number; code: string; message: string; path: string; timestamp: InstantUTC;
  fields: { field: string; message: string }[];
}

// ---- Auth
interface RegisterRequest { name: string; email: string; password: string } // role é ignorado: não enviar
interface RegisterResponse { id: UUID; name: string; email: string; role: 'USER' | 'WAITER' | 'OWNER'; active: boolean | null; createdAt: LocalDateTime }
interface LoginRequest { email: string; password: string }
interface LoginResponse {
  token: string;
  user: { id: UUID; name: string; email: string; role: 'USER' | 'WAITER' | 'OWNER';   // papel global legado
          stripeCustomerId: string | null; subscriptionId: string | null;
          subscriptionActive: boolean | null; subscriptionDate: LocalDateTime | null }; // legados
}
interface ForgotPasswordRequest { email: string }
interface ResetPasswordRequest { token: string; newPassword: string }

// ---- /me
type SubscriptionAccess = 'OPERATIONAL' | 'GRACE' | 'RESTRICTED';
interface Subscription { access: SubscriptionAccess; stripeStatus: string; graceEndsAt: InstantUTC | null; currentPeriodEnd: InstantUTC | null }
interface Membership { establishmentId: UUID; establishmentName: string; establishmentActive: boolean | null; role: 'OWNER' | 'WAITER'; subscription: Subscription }
interface MeResponse { id: UUID; name: string; email: string; establishments: Membership[]; pendingSubscription: Subscription | null }
interface UpdateProfileRequest { name: string; email?: string } // email só se igual ao atual
interface ChangePasswordRequest { currentPassword: string; newPassword: string } // 6 a 72 caracteres, máx. 72 bytes

// ---- Estabelecimentos e vínculos
interface CreateEstablishmentRequest { name: string; defaultServiceFeePercentage?: Percent | null }
interface EstablishmentSummary { id: UUID; name: string; active: boolean | null; createdAt: LocalDateTime }
interface FindAllEstablishmentsResponse { establishments: EstablishmentSummary[] }
interface EstablishmentByUser extends EstablishmentSummary { role: 'OWNER' | 'WAITER' }
interface UpdateEstablishmentRequest { name: string; active?: boolean } // active ausente mantém o atual
interface AddUserToEstablishmentRequest { userId: UUID; role: 'WAITER' | 'OWNER' }
interface AddUserToEstablishmentResponse { id: UUID; userId: UUID; establishmentId: UUID; role: 'WAITER' | 'OWNER' }

// ---- Solicitações
type JoinRequestStatus = 'PENDING' | 'ACCEPTED' | 'REJECTED';
interface CreateJoinRequest { establishmentId: UUID }
interface JoinRequestResponse { id: UUID; establishmentId: UUID; userId: UUID; status: JoinRequestStatus }
interface UpdateJoinRequestStatus { status: 'ACCEPTED' | 'REJECTED' }
interface UserSummary { id: UUID; name: string; email: string }
interface EstablishmentMember { userId: UUID; name: string; email: string; role: 'OWNER' | 'WAITER' | 'USER'; userActive: boolean }
interface UpdateMemberRoleRequest { role: 'OWNER' | 'WAITER' }
interface ServiceFeeConfig { establishmentId: UUID; serviceFeePercentage: Percent }
interface ServiceFeeConfigRequest { serviceFeePercentage: Percent } // 0 a 100, até 2 casas

// ---- Stripe
interface CheckoutRequest { plan: string; priceId?: string; establishmentId?: UUID }
interface UrlResponse { url: string }

// ---- InfinitePay
interface InfinitePayConfigRequest { handle: string; docNumber: string }
interface InfinitePayConfigResponse { id: UUID; establishmentId: UUID; handle: string; docNumberMasked: string | null; active: boolean; updatedByName: string | null; createdAt: InstantUTC; updatedAt: InstantUTC }

// ---- Produtos, mesas, cartões
interface ProductRequest { name: string; price: Money; establishment: UUID; description?: string; category?: string }
interface ProductResponse { id: UUID; name: string; description: string | null; category: string | null; price: Money; active: boolean | null; createdAt: LocalDateTime; establishmentId: UUID }
interface CreateTableRequest { number: number; establishment: UUID }
interface UpdateTableRequest { number: number }
interface TableResponse { id: UUID; number: number; status: 'OPEN' | 'CLOSED'; createdAt: LocalDateTime; establishmentId: UUID; cardId: UUID | null; active: boolean | null; occupied: boolean | null; openOrderId: UUID | null }
interface CreateCardRequest { cardId: string; active?: boolean; estabilishment: UUID } // cardId = código NFC; grafia "estabilishment" obrigatória
interface CardResponse { id: UUID; cardCode: string; active: boolean | null; createdAt: LocalDateTime; establishmentId: UUID }

// ---- Comanda
interface CreateOrderRequest { table: UUID }
interface CreateOrderResponse { id: UUID; status: string; tableNumber: number }
interface CancelOrderRequest { reason?: string } // opcional; máx. 255
interface OrderCancellation {
  orderId: UUID; status: 'CANCELED'; tableNumber: number; cardCode: string | null; createdAt: LocalDateTime;
  canceledAt: InstantUTC; canceledByUserId: UUID; canceledByName: string; cancelReason: string | null;
  subtotalAmount: Money; serviceFeePercentage: Percent; serviceFeeWaived: boolean; serviceFeeAmount: Money; totalAmount: Money;
}
interface AddItemsRequest { cardCode: string; tableId: UUID; items: { productId: UUID; quantity: number }[] } // price é ignorado: não enviar
interface OrderItem { id: UUID; quantity: number; price: Money; product: { id: UUID; name: string; unitPrice: Money } }
interface OrderView {
  orderId: string; status: 'OPEN' | 'CLOSED' | 'CANCELED'; tableNumber: number; items: OrderItem[];
  subtotalAmount: Money; serviceFeePercentage: Percent; serviceFeeAmount: Money; totalAmount: Money;
  serviceFeeWaived: boolean; createdAt: LocalDateTime; closedAt: LocalDateTime | null;
}
interface OrderHistoryQuery { // GET /order/history (query string)
  startDate?: string; endDate?: string;          // yyyy-MM-dd, inclusivos
  status?: ('OPEN' | 'CLOSED' | 'CANCELED')[];   // enviar como status=A,B
  page?: number; size?: number;                   // padrão 0 e 20; size máx. 100
}
interface OrderHistoryItem {
  orderId: UUID; status: 'OPEN' | 'CLOSED' | 'CANCELED'; tableNumber: number; cardCode: string | null;
  createdAt: LocalDateTime; closedAt: LocalDateTime | null;
  subtotalAmount: Money; serviceFeePercentage: Percent | null; serviceFeeWaived: boolean; serviceFeeAmount: Money;
  totalAmount: Money; paidAmount: Money; pendingAmount: Money; balanceDue: Money; legacyUntracked: boolean;
  canceledAt: InstantUTC | null; canceledByName: string | null; cancelReason: string | null;
  refundedAmount: Money; pendingRefundAmount: Money; netPaidAmount: Money;
}
interface OrderHistoryPage {
  content: OrderHistoryItem[]; page: number; size: number; totalElements: number; totalPages: number; hasNext: boolean;
}

// ---- Financeiro
type PaymentStatus = 'PENDING' | 'DEVICE_REPORTED' | 'CONFIRMED' | 'REJECTED' | 'CANCELED';
interface CashPaymentRequest { amount?: Money; receivedAmount: Money; clientRequestId?: UUID }
interface ServiceFeeWaiverRequest { waived: boolean }
interface TapStartRequest { paymentMethod: 'CREDIT' | 'DEBIT'; installments?: number; amount?: Money; clientRequestId?: UUID }
interface TapDeviceReportRequest { orderId: string; transactionNsu?: string; authorizationCode?: string; cardBrand?: string; userId?: string; accessId?: string; handle?: string; merchantDocument?: string; warning?: string }
interface ReasonRequest { reason?: string } // reject e cancel; máx. 255
interface TapDeviceIncident { id: UUID; kind: 'LATE' | 'DIVERGENT'; paymentStatus: PaymentStatus; reportedAt: InstantUTC; reportedByName: string | null; reportedOrderId: string | null; transactionNsu: string | null; authorizationCode: string | null; cardBrand: string | null; deviceUserId: string | null; deviceAccessId: string | null; merchantHandle: string | null; merchantDocumentMasked: string | null; deviceWarning: string | null }
interface OrderPayment {
  id: UUID; method: 'CASH' | 'INFINITEPAY_TAP'; provider: 'MANUAL' | 'INFINITEPAY'; status: PaymentStatus;
  amount: Money; receivedAmount: Money | null; changeAmount: Money | null;
  transactionNsu: string | null; authorizationCode: string | null; createdByName: string | null;
  createdAt: InstantUTC; confirmedAt: InstantUTC | null; rejectedAt: InstantUTC | null; rejectionReason: string | null;
  tapPaymentMethod: 'CREDIT' | 'DEBIT' | null; installments: number | null; reportedOrderId: string | null;
  cardBrand: string | null; deviceUserId: string | null; deviceAccessId: string | null; merchantHandle: string | null;
  merchantDocumentMasked: string | null; deviceWarning: string | null; sentHandle: string | null;
  sentDocNumberMasked: string | null; handleMatches: boolean | null; documentMatches: boolean | null;
  deviceIncidents: TapDeviceIncident[];
  refundedAmount: Money; pendingRefundAmount: Money; refundableAmount: Money; // V13
}
interface OrderFinancialSummary {
  orderId: UUID; status: 'OPEN' | 'CLOSED' | 'CANCELED'; subtotal: Money; serviceFeePercentage: Percent;
  serviceFeeWaived: boolean; serviceFeeAmount: Money; total: Money; paidAmount: Money; pendingAmount: Money;
  balanceDue: Money; availableToPay: Money; canClose: boolean; legacyUntracked: boolean; payments: OrderPayment[];
  refundedAmount: Money; pendingRefundAmount: Money; netPaidAmount: Money; refundableAmount: Money; // V13
}
type RefundStatus = 'PENDING' | 'CONFIRMED' | 'FAILED' | 'CANCELED';
interface RefundRequest { amount?: Money; reason: string; clientRequestId?: UUID }
interface ConfirmRefundRequest { providerReference?: string }
interface FailRefundRequest { reason: string }
interface Refund {
  id: UUID; orderId: UUID; paymentId: UUID; paymentMethod: 'CASH' | 'INFINITEPAY_TAP'; amount: Money;
  status: RefundStatus; reason: string; requiresExternalConfirmation: true;
  settlementMode: 'MANUAL_CASH' | 'MANUAL_INFINITEPAY'; moneyReturned: boolean;
  requestedAt: InstantUTC; requestedByUserId: UUID; requestedByName: string;
  confirmedAt: InstantUTC | null; confirmedByUserId: UUID | null; confirmedByName: string | null;
  providerReference: string | null; resolvedAt: InstantUTC | null; resolvedByName: string | null; failureReason: string | null;
}
interface TapStartResponse {
  paymentId: UUID; orderId: UUID; status: PaymentStatus; amount: Money; amountInCents: number; reference: string;
  paymentMethod: 'credit' | 'debit'; installments: number | null; handle: string; docNumber: string;
  created: boolean; summary: OrderFinancialSummary;
}

// ---- Dashboard
interface DashboardResponse {
  revenue: Money; completedOrders: number; averageTicket: Money;           // brutos
  salesByDay: { date: string; revenue: Money; netRevenue: Money }[];
  topProducts: { productId: string; name: string; quantity: number; revenue: Money }[];
  refundedAmount: Money; pendingRefundAmount: Money; netRevenue: Money;    // estornos (V13)
}
```

### 11.3 Enums

| Enum | Valores | Onde aparece |
|---|---|---|
| `UserRoleEnum` | `USER`, `WAITER`, `OWNER` | `/me` e vínculos (`WAITER`/`OWNER`); `user.role` do login é o papel global (`USER`) |
| `JoinRequestStatus` | `PENDING`, `ACCEPTED`, `REJECTED` | solicitações |
| `OrderStatusEnum` | `OPEN`, `CLOSED`, `CANCELED` | comanda, resumo e histórico. `CANCELED` é produzido por `POST /order/cancel/{orderId}` e é final |
| `TableStatusEnum` | `OPEN` (livre), `CLOSED` (ocupada) | mesa (legado) |
| `SubscriptionAccess` | `OPERATIONAL`, `GRACE`, `RESTRICTED` | `/me`, sync |
| `stripeStatus` (string) | status da Stripe (`active`, `trialing`, `past_due`, `canceled`, `unpaid`, `incomplete`…) ou `none` / `unverified` | `/me`, sync |
| `PaymentStatusEnum` | `PENDING`, `DEVICE_REPORTED`, `CONFIRMED`, `REJECTED`, `CANCELED` | pagamentos |
| `PaymentMethodEnum` | `CASH`, `INFINITEPAY_TAP` | pagamentos |
| `PaymentProviderEnum` | `MANUAL`, `INFINITEPAY` | pagamentos |
| `TapPaymentMethodEnum` | `CREDIT`, `DEBIT` (na resposta do start: `credit`/`debit`) | InfiniteTap |
| `TapDeviceIncidentKindEnum` | `LATE`, `DIVERGENT` | `deviceIncidents` |
| `RefundStatusEnum` | `PENDING`, `CONFIRMED`, `FAILED`, `CANCELED` | estornos (só `CONFIRMED` é devolvido) |

### 11.4 Campos calculados exclusivamente pelo Backend

Nunca envie e nunca use como fonte de verdade um valor calculado no Mobile: `subtotal*`, `serviceFeePercentage` (efetivo), `serviceFeeAmount`, `total*`, `paidAmount`, `pendingAmount`, `balanceDue`, `availableToPay`, `canClose`, `legacyUntracked`, `refundedAmount`, `pendingRefundAmount`, `netPaidAmount`, `refundableAmount`, `moneyReturned`, `items[].price`, `changeAmount`, `amountInCents`, `reference`, `status` de pagamento e de comanda, `occupied`, `openOrderId`, `cardId` da mesa, `access`, `graceEndsAt`, papéis e vínculos, `handleMatches`/`documentMatches`, `created`.

---

## 12. Erros da API

Formato na [seção 1.1](#11-corpo-de-erro-todas-as-rotas). Ações sugeridas: **Msg** = exibir a mensagem; **Login** = apagar o token e ir ao login; **/me** = recarregar o `/me`; **Ctx** = refazer a escolha do estabelecimento; **Comanda** = recarregar a comanda e o resumo; **OWNER** = informar que a ação é do responsável.

### 12.1 Autenticação e autorização

| HTTP | Código | Significado | Quando ocorre | Ação no Mobile |
|---|---|---|---|---|
| 401 | `TOKEN_MISSING` | sem token | rota protegida sem `Authorization` | Login |
| 401 | `TOKEN_INVALID` | token inválido | malformado, assinatura inválida, usuário inexistente ou emitido antes da última troca de senha | Login |
| 401 | `TOKEN_EXPIRED` | token expirado | `exp` vencido | Login |
| 401 | `UNAUTHENTICATED` | não autenticado (genérico) | outra falha de autenticação | Login |
| 401 | `INVALID_CREDENTIALS` | login recusado | e-mail ou senha errados | Msg no formulário |
| 403 | `USER_INACTIVE` | usuário inativo | login ou token de usuário desativado | Msg e Login |
| 429 | `RATE_LIMITED` | muitas tentativas | login acima do limite (header `Retry-After`); troca de senha acima do limite (tempo na `message`) | Msg com o tempo de espera |
| 400 | `PROFILE_FIELD_NOT_EDITABLE` | campo não editável | `PATCH /me` com campo além de `name` e `email` | Bug do app |
| 400 | `EMAIL_CHANGE_NOT_SUPPORTED` | troca de e-mail indisponível | `PATCH /me` com e-mail diferente do atual | Msg |
| 400 | `CURRENT_PASSWORD_INCORRECT` | senha atual errada | `POST /me/password` | Msg no formulário (não deslogar) |
| 400 | `NEW_PASSWORD_SAME_AS_CURRENT` | senha repetida | `POST /me/password` com a mesma senha | Msg no formulário |
| 403 | `PERMISSION_DENIED` | sem permissão | papel insuficiente (ex.: WAITER em rota de OWNER), recurso de outro usuário | OWNER (esconda a ação para esse papel) |

### 12.2 Contexto do estabelecimento

| HTTP | Código | Significado | Quando ocorre | Ação no Mobile |
|---|---|---|---|---|
| 400 | `ESTABLISHMENT_CONTEXT_REQUIRED` | falta o estabelecimento | vários vínculos e sem `X-Establishment-Id`; checkout sem `establishmentId` com vários estabelecimentos OWNER | Ctx |
| 400 | `INVALID_ESTABLISHMENT_ID` | header inválido | `X-Establishment-Id` não é UUID | Ctx (bug do app) |
| 403 | `MEMBERSHIP_REQUIRED` | sem vínculo | header de estabelecimento sem vínculo, ou usuário sem vínculo | /me e Ctx |

### 12.3 Assinatura e Stripe

| HTTP | Código | Significado | Quando ocorre | Ação no Mobile |
|---|---|---|---|---|
| 403 | `SUBSCRIPTION_INACTIVE` | assinatura restrita | operação bloqueada em `RESTRICTED` | /me; Msg; OWNER: oferecer portal |
| 403 | `SUBSCRIPTION_REQUIRED` | falta assinatura pendente | `POST /establishments` sem assinatura pendente operacional | Levar ao checkout |
| 409 | `SUBSCRIPTION_ALREADY_ACTIVE` | já assinado | checkout com assinatura operacional | /me |
| 409 | `STRIPE_CUSTOMER_MISSING` | sem cliente Stripe | checkout ou portal de usuário sem cliente | Msg (suporte) |
| 400 | `PLAN_NOT_ALLOWED` | plano inválido | `plan`/`priceId` fora da lista permitida | Msg (bug ou configuração) |
| 404 | `SUBSCRIPTION_NOT_FOUND` | sem assinatura | sync de estabelecimento sem assinatura | Msg |
| 502 | `STRIPE_UNAVAILABLE` | Stripe fora | cadastro, portal ou sync com falha na Stripe | Msg e tentar de novo |

### 12.4 Validação e recursos

| HTTP | Código | Significado | Quando ocorre | Ação no Mobile |
|---|---|---|---|---|
| 400 | `VALIDATION_ERROR` | campos inválidos | Bean Validation; detalhes em `fields` | Msg por campo |
| 400 | `BAD_REQUEST` | requisição inválida | JSON malformado, UUID inválido no path, parâmetro de query em formato inválido (data, enum, número), regras sem código próprio (ex.: token de senha, `period` inválido, lote vazio) | Msg |
| 400 | `INVALID_DATE_RANGE` | período inválido | histórico: `startDate` depois de `endDate` ou data fora de 1970-01-01…9999-12-30 | Corrigir o filtro |
| 400 | `INVALID_PAGINATION` | paginação inválida | histórico: `page` < 0 ou `size` fora de 1…100 | Bug do app |
| 404 | `NOT_FOUND` | não encontrado | recurso inexistente **ou de outro estabelecimento** | Msg e recarregar a lista |
| 405 | `METHOD_NOT_ALLOWED` | método errado | bug do app | — |
| 409 | `EMAIL_ALREADY_REGISTERED` | e-mail em uso | cadastro | Msg no formulário |
| 409 | `CONFLICT` | conflito genérico | ex.: cartão já ativo, número de mesa repetido, comanda não aberta (remover item, fechar), decisão de vínculo inválida | Msg e recarregar |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | corpo não JSON | bug do app | — |
| 500 | `INTERNAL_ERROR` | erro interno | falha inesperada | Msg genérica e tentar de novo |

### 12.5 Solicitações de entrada

| HTTP | Código | Significado | Quando ocorre | Ação no Mobile |
|---|---|---|---|---|
| 409 | `ALREADY_MEMBER` | já é membro | solicitação para estabelecimento com vínculo | /me |
| 409 | `JOIN_REQUEST_PENDING_EXISTS` | já há pendente | nova solicitação com outra pendente | Mostrar a pendente |
| 409 | `JOIN_REQUEST_ALREADY_DECIDED` | decisão tomada | OWNER tenta mudar uma decisão | Recarregar a lista |
| 409 | `JOIN_REQUEST_NOT_PENDING` | não pendente | cancelar solicitação já decidida | Recarregar `/me` das solicitações |
| 400 | `INVALID_ROLE` | papel não atribuível | funcionários: `role` = `USER` | Bug do app |
| 404 | `MEMBER_NOT_FOUND` | membro inexistente | funcionários: `userId` sem vínculo com o estabelecimento do path | Recarregar a lista de membros |
| 409 | `LAST_OWNER` | último OWNER | funcionários: rebaixar ou remover o último OWNER ativo | Explicar que é preciso promover outro OWNER antes |

### 12.6 Mesas, cartões e comandas

| HTTP | Código | Significado | Quando ocorre | Ação no Mobile |
|---|---|---|---|---|
| 409 | `TABLE_OCCUPIED` | mesa ocupada | abrir comanda ou incluir itens em mesa com outra comanda; desativar mesa com comanda aberta | Msg e recarregar mesas |
| 409 | `CARD_IN_USE` | cartão em uso | cartão com comanda em outra mesa; desativar cartão em uso | Msg; abrir a comanda do cartão |
| 409 | `CARD_INACTIVE` | cartão inativo | abrir comanda com cartão desativado | Msg; OWNER reativa |
| 409 | `TABLE_INACTIVE` | mesa inativa | abrir comanda em mesa desativada | Recarregar mesas |
| 409 | `PRODUCT_INACTIVE` | produto inativo | incluir produto desativado | Recarregar produtos |
| 409 | `ORDER_CLOSED` | comanda fechada | cancelar comanda já fechada | Recarregar a comanda |
| 409 | `ORDER_HAS_CONFIRMED_PAYMENTS` | há pagamento confirmado | cancelar comanda com dinheiro ou Tap confirmado | Explicar que a venda precisa de estorno |
| 409 | `ORDER_HAS_PENDING_PAYMENTS` | tentativa em andamento | cancelar comanda com Tap `PENDING` ou `DEVICE_REPORTED` | Resolver a tentativa (OWNER) e tentar de novo |
| 410 | `TABLE_CARD_LINK_REMOVED` | rota removida | `PATCH /tables/{id}/card` | Remover a chamada |

### 12.7 Financeiro

| HTTP | Código | Significado | Quando ocorre | Ação no Mobile |
|---|---|---|---|---|
| 409 | `BALANCE_DUE` | saldo pendente | fechar com saldo ou reserva | Comanda; levar à cobrança |
| 409 | `PAYMENT_EXCEEDS_BALANCE` | valor acima do disponível | pagamento > `availableToPay` | Comanda |
| 409 | `NOTHING_TO_PAY` | nada a pagar | `availableToPay` = 0 (pode haver reserva) | Comanda |
| 409 | `PAYMENTS_EXCEED_TOTAL` | total abaixo do pago | remover item ou dispensar taxa deixaria total < pago + reservado | Msg |
| 409 | `ORDER_NOT_OPEN` | comanda não aberta | pagamento, dispensa ou conciliação em comanda fechada | Comanda |
| 409 | `IDEMPOTENCY_KEY_REUSED` | chave reutilizada | mesmo `clientRequestId` com outros dados | Gerar nova chave e Comanda |
| 400 | `CASH_RECEIVED_INSUFFICIENT` | recebido insuficiente | `receivedAmount` < `amount` | Msg no formulário |
| 409 | `REFUND_ORDER_NOT_CLOSED` | comanda não fechada | estorno em comanda aberta ou cancelada | Msg |
| 409 | `REFUND_PAYMENT_NOT_CONFIRMED` | pagamento não confirmado | estorno de pagamento pendente, recusado ou cancelado | Recarregar pagamentos |
| 409 | `REFUND_PENDING_EXISTS` | estorno pendente | nova solicitação com outra pendente no mesmo pagamento | Confirmar ou encerrar a pendente |
| 409 | `REFUND_EXCEEDS_AVAILABLE` | acima do estornável | `amount` > `refundableAmount` do pagamento | Msg no formulário |
| 409 | `NOTHING_TO_REFUND` | nada a estornar | pagamento já estornado por inteiro | Recarregar |
| 409 | `REFUND_NOT_PENDING` | estorno encerrado | confirmar, falhar ou cancelar estorno já encerrado | Recarregar a lista |

### 12.8 InfinitePay e InfiniteTap

| HTTP | Código | Significado | Quando ocorre | Ação no Mobile |
|---|---|---|---|---|
| 404 / 409 | `INFINITEPAY_NOT_CONFIGURED` | sem conta | consulta ou desativação sem configuração (404); início do Tap sem conta (409) | OWNER: tela de configuração |
| 400 | `INFINITEPAY_INVALID_DOC_NUMBER` | documento inválido | não tem 11 nem 14 dígitos | Msg no formulário |
| 409 | `INFINITEPAY_CONFIG_CONFLICT` | criação simultânea | dois `PUT` ao mesmo tempo | Tentar de novo |
| 503 | `DOCUMENT_ENCRYPTION_UNAVAILABLE` | criptografia indisponível | servidor sem chave de documentos | Msg (configuração do servidor) |
| 400 | `TAP_PAYMENT_METHOD_REQUIRED` | falta modalidade | início sem `paymentMethod` | Msg |
| 400 | `TAP_INSTALLMENTS_INVALID` | parcelas inválidas | crédito fora de 1–12, parcela < R$ 1,00, débito com parcelas | Msg |
| 400 | `TAP_AMOUNT_BELOW_MINIMUM` | valor baixo | < R$ 1,00 | Msg |
| 422 | `TAP_ORDER_ID_MISMATCH` | retorno de outra tentativa | `orderId` ≠ `reference` | Msg; conferir a tentativa |
| 409 | `TAP_DEVICE_REPORT_DIVERGENT` | retorno divergente | NSU diferente do registrado | Msg; OWNER confere no detalhe |
| 409 | `TAP_DEVICE_REPORT_LATE` | retorno tardio | depois de `CANCELED`/`REJECTED` | Msg; OWNER confere no detalhe |
| 409 | `TAP_DEVICE_REPORT_REQUIRED` | sem retorno | `confirm` com o pagamento ainda `PENDING` | Aguardar o retorno ou cancelar |
| 409 | `TAP_CANCEL_NOT_ALLOWED` | cancelar não permitido | `cancel` depois do retorno | Confirmar ou recusar |
| 409 | `PAYMENT_NOT_PENDING` | pagamento finalizado | conciliar pagamento já final | Comanda |
| 410 | `TAP_LEGACY_ROUTE_REMOVED` | rota removida | `POST …/payments/infinitepay-tap` | Remover a chamada |

### 12.9 Exemplos

```json
// 400 validação (POST /products sem preço)
{ "status": 400, "code": "VALIDATION_ERROR", "message": "…", "path": "/products", "timestamp": "…Z",
  "fields": [ { "field": "price", "message": "<texto do Bean Validation>" } ] }

// 400 contexto ausente (usuário com 2 vínculos, GET /products sem header)
{ "status": 400, "code": "ESTABLISHMENT_CONTEXT_REQUIRED", "message": "Informe o estabelecimento no header X-Establishment-Id", "path": "/products", "timestamp": "…Z", "fields": [] }

// 403 WAITER tentando InfiniteTap
{ "status": 403, "code": "PERMISSION_DENIED", "message": "Somente o proprietário pode executar esta operação", "path": "/order/…/payments/infinitepay-tap/start", "timestamp": "…Z", "fields": [] }

// 403 assinatura restrita ao incluir itens
{ "status": 403, "code": "SUBSCRIPTION_INACTIVE", "message": "Assinatura do estabelecimento inativa. …", "path": "/order/items", "timestamp": "…Z", "fields": [] }

// 409 mesa ocupada (mensagem legada em inglês)
{ "status": 409, "code": "TABLE_OCCUPIED", "message": "Table is already linked to another card.", "path": "/order/items", "timestamp": "…Z", "fields": [] }
```

---

## 13. Matriz de permissões

| Funcionalidade | OWNER | WAITER | Sem vínculo (autenticado) |
|---|---|---|---|
| Cadastro, login, recuperação de senha | sim | sim | sim (público) |
| `/me` | sim | sim | sim |
| Alterar o próprio nome e a própria senha (`PATCH /me`, `POST /me/password`) | sim | sim | sim (nunca papel, vínculos ou outro usuário) |
| Criar estabelecimento | com assinatura pendente | com assinatura pendente | com assinatura pendente |
| Consultar o estabelecimento | sim | sim | não (403) |
| Alterar/desativar estabelecimento | sim | não (403) | não |
| Listar estabelecimentos ativos | sim | sim | sim |
| Pedir entrada, ver e cancelar as próprias solicitações | sim | sim | sim |
| Ver e decidir solicitações do estabelecimento | sim | não (403) | não |
| Consultar nomes de usuários (`/users/by-ids`) | sim | não (403) | não |
| Listar funcionários, alterar papel, remover vínculo | sim (sempre resta ao menos um OWNER ativo) | não (403), nem o próprio papel | não |
| Consultar a taxa de serviço | sim | sim | não |
| Alterar a taxa de serviço | sim (assinatura operacional) | não (403) | não |
| Checkout e portal Stripe | sim | só checkout sem estabelecimento (assinatura pendente) e portal próprio | idem WAITER |
| Sincronizar assinatura | sim | não (403) | não |
| Configuração InfinitePay | sim | não (403) | não |
| Listar/consultar produtos | sim | sim | não |
| Criar/alterar/desativar produtos | sim | não (403) | não |
| Listar/consultar mesas | sim | sim | não |
| Criar/alterar/desativar mesas | sim | não (403) | não |
| Listar/cadastrar/desativar cartões | sim | não (403) | não |
| Consultar comanda, abrir, incluir e remover itens | sim | sim | não |
| Fechar comanda | sim | sim | não |
| Cancelar comanda aberta | sim | sim | não |
| Histórico de pedidos (`/order/history`) | sim | sim (mesmos campos, só totais) | não |
| Resumo financeiro | completo | totais e só pagamentos em dinheiro | não |
| Pagamento em dinheiro | sim | sim | não |
| Dispensar/restaurar taxa | sim | não (403) | não |
| Estornos (solicitar, confirmar, encerrar, listar) | sim | não (403); vê só os totais no resumo | não |
| InfiniteTap (todas as etapas e detalhe) | sim | não (403) | não |
| Dashboard | sim | não (403) | não |
| Criar a cozinha | sim (assinatura operacional) | não (403) | não |
| Consultar se a cozinha existe | sim | sim | não |
| Fila da cozinha e estados de preparo | sim | não (403) | não |
| Notificações próprias (listar, contar, marcar lidas) | sim | sim | não (403 `MEMBERSHIP_REQUIRED`) |

O papel **KITCHEN** (V15) só acessa: `GET /me`, a cozinha (consulta, fila, detalhe e estados), as próprias notificações e o tempo real da fila. Todas as demais rotas de estabelecimento (comandas, produtos, mesas, cartões, histórico, pagamentos, estornos, dashboard, membros, taxa, InfinitePay, assinatura) respondem 403. Detalhes em [kitchen-realtime.md](kitchen-realtime.md#1-papéis).

---

## 14. Segurança

**Nunca armazenar no Mobile:**
- a senha do usuário (nem em cache de formulário);
- o `docNumber` completo devolvido pelo início do Tap: use-o só para montar o deep link e descarte;
- dados de conciliação do Tap fora da tela do OWNER;
- o JWT fora do armazenamento do app. Recomendação: `expo-secure-store` em vez de AsyncStorage puro, se possível.

**O cliente não pode definir:** preço do item (`price` é ignorado), totais, taxa efetiva, troco, status de pagamento ou comanda, ocupação de mesa, papel (`role` do cadastro é ignorado), vínculo (o `userId` da solicitação é ignorado) e o estabelecimento além do próprio vínculo (o header só escolhe entre os vínculos existentes).

**Exclusivo do OWNER:** NSU, código de autorização, modalidade e parcelas do Tap, conta enviada e devolvida, `handleMatches`/`documentMatches`, `deviceIncidents`, configuração InfinitePay, documento mascarado, dashboard, nomes e e-mails de solicitantes. O WAITER recebe só os totais da comanda e os pagamentos em dinheiro, inclusive em respostas repetidas.

**Proteção de documentos:** CPF/CNPJ (configuração e retorno do app) ficam criptografados no banco (AES-256-GCM, chave fora do banco), não são registrados em log e saem sempre mascarados, exceto o `docNumber` do início do Tap.

**Idempotência:** use `clientRequestId` em todo pagamento (dinheiro e Tap) para que uma nova tentativa após timeout não cobre duas vezes.

**Operações não reversíveis pela API:** fechar comanda; `CONFIRMED`, `REJECTED` e `CANCELED` de pagamento; remover item (remova e inclua de novo, se for o caso); decidir uma solicitação de entrada. Peça confirmação ao usuário antes delas.

**Rotas legadas removidas** (sempre 410): `PATCH /tables/{id}/card` e `POST /order/{orderId}/payments/infinitepay-tap`. **Campos legados** sem efeito ou só informativos: `role` do cadastro, `user.role`/`subscriptionActive`/`subscriptionId`/`subscriptionDate` do login, `status` da mesa, `active` do `POST /card`, `price` dos itens, `userId` da solicitação.

**Assinatura:** o estado vem só do servidor (webhook da Stripe com assinatura verificada, ou o sync). O deep link `cardorder://success` não libera nada.

**Deep links de pagamento:** parâmetros vindos de deep link (NSU, autorização, status) nunca confirmam pagamento; só registram o retorno para conciliação.

---

## 15. Fluxos operacionais

### A — Cadastro e autenticação
1. `POST /auth/register` → 201.
2. `POST /auth/login` → guardar o `token` e configurar o `Authorization` no Axios.
3. Ao abrir o app com token salvo: `GET /me`. 200 = sessão válida; 401 = apagar o token e ir ao login.
4. A partir do `/me`: sem vínculos e sem `pendingSubscription` → telas "assinar e criar estabelecimento" ou "pedir entrada"; com `pendingSubscription` operacional → "criar estabelecimento"; um vínculo → usá-lo como ativo; vários → tela de escolha.

### B — Estabelecimento (OWNER)
1. `POST /stripe/checkout` `{ "plan": "<código>" }` **sem** `establishmentId` → abrir a `url`.
2. Retorno `cardorder://success`: consultar `GET /me` até `pendingSubscription.access` ser `OPERATIONAL` (PRECISA VALIDAR o tempo do webhook; mostre "processando" e permita tentar de novo).
3. `POST /establishments` `{ "name", "defaultServiceFeePercentage"? }` → 201. Com 403 `SUBSCRIPTION_REQUIRED`, a assinatura pendente ainda não está operacional: volte ao passo 2.
4. `GET /me`: o novo vínculo aparece como `OWNER`, com a assinatura associada → definir como estabelecimento ativo.
5. Opcional: `PUT /establishments/{id}/infinitepay-config` para usar o Tap.
6. Segundo estabelecimento: exige nova assinatura pendente. Um checkout sem `establishmentId` de quem já é OWNER de um estabelecimento é direcionado a ele (e falha com 409 se já estiver ativo); com vários, falha com 400. PRECISA VALIDAR esse caso de negócio.

### C — Entrada do WAITER
1. Funcionário: `GET /establishments` (busca por nome) → `POST /establishment-join-requests` `{ "establishmentId" }` → 201 `PENDING`.
2. Funcionário acompanha: `GET /establishment-join-requests/me`.
3. OWNER: `GET /establishment-join-requests/establishment/{id}/pending` + `POST /users/by-ids` com os `userId` (nomes e e-mails).
4. OWNER: `PATCH /establishment-join-requests/{requestId}/status` `{ "status": "ACCEPTED" }` (ou `"REJECTED"`). O aceite cria o vínculo WAITER.
5. Funcionário: `GET /me` → novo vínculo `WAITER`. Com `ACCEPTED` em `/establishment-join-requests/me`, recarregue o `/me`.
6. Opcional (legado): `POST /establishments/{id}` `{ "userId", "role": "WAITER" }` só confirma.

### D — Operação (OWNER, assinatura operacional)
1. Produtos: `POST /products` (ou `/products/batch`) com `establishment`.
2. Mesas: `POST /tables` `{ "number", "establishment" }`.
3. Cartões: ler o NFC → `POST /card` `{ "cardId": "<código lido>", "estabilishment" }`.
4. Conferir: `GET /products`, `GET /tables/establishment/{id}`, `GET /card` (com o header).
5. Abertura da comanda: ver o fluxo E (a comanda abre no primeiro `POST /order/items` ou com `POST /order/by-card/{cardCode}`).

### E — Comanda (OWNER ou WAITER)
1. Ler o cartão NFC → `GET /order/by-card/{cardCode}`:
   - 200: comanda aberta (use `orderId` e `tableNumber`);
   - 404 "Card not linked to any table.": cartão livre → escolher mesa;
   - 404 "Card not found": cartão não cadastrado neste estabelecimento → avisar (OWNER cadastra).
2. Mesa (cartão livre): `GET /tables/establishment/{id}` → escolher uma com `active === true` e `occupied === false`.
3. Incluir itens: `POST /order/items` `{ cardCode, tableId, items: [{ productId, quantity }] }` → 200 com a visão atualizada (abre a comanda se preciso).
4. Consultar detalhes: `GET /order/by-card/{cardCode}` (itens e totais) e `GET /order/{orderId}/payments` (saldo).
5. Remover item: `DELETE /order/items/{itemId}?reason=...` → recarregar a visão.
6. Desistência antes de qualquer pagamento: `POST /order/cancel/{orderId}` com `{ "reason": "..." }` → mesa e cartão livres. Com pagamento confirmado, o cancelamento é recusado.

### F — Venda em dinheiro
1. `GET /order/{orderId}/payments` → exibir `total`, `paidAmount`, `pendingAmount`, `availableToPay`.
2. `POST /order/{orderId}/payments/cash` `{ "amount"?, "receivedAmount", "clientRequestId" }` → exibir o `changeAmount` do pagamento criado e o novo saldo.
3. Repetir (parcial ou misto) até `canClose: true`.
4. `POST /order/close/{orderId}` → 204. Mesa e cartão ficam livres.

### G — Venda com InfinitePay Tap (somente OWNER)
1. Pré-requisito: `GET /establishments/{id}/infinitepay-config` → 200.
2. `POST /order/{orderId}/payments/infinitepay-tap/start` `{ "paymentMethod", "installments"?, "amount"?, "clientRequestId" }` → `PENDING`, valor reservado.
3. Montar o deep link (seção 8.5) e abrir o app InfinitePay.
4. Na `result_url` (sucesso **ou** erro): `POST …/payments/{paymentId}/device-report` com os parâmetros recebidos → `DEVICE_REPORTED`. Nada é confirmado.
5. OWNER confere o NSU no extrato InfinitePay (`GET …/payments/{paymentId}` mostra os dados) e chama `confirm` (quita) ou `reject` (libera). Desistência antes do retorno: `cancel`.
6. Retornos tardios ou divergentes respondem 409 e ficam em `deviceIncidents`, sem alterar nada.
7. `canClose: true` → `POST /order/close/{orderId}`.

### H — Trocar de estabelecimento
1. `GET /me` → escolher outro `establishmentId`.
2. Atualizar o valor salvo e o header `X-Establishment-Id`; recarregar produtos, mesas, cartões e comandas.

### I — Assinatura em atraso
1. `access: "GRACE"`: avisar com `graceEndsAt` e oferecer `POST /stripe/portal` (OWNER).
2. `access: "RESTRICTED"`: esconder abrir comanda, incluir itens e cadastros (o servidor responde 403 `SUBSCRIPTION_INACTIVE`); consultas, pagamentos e fechamento continuam.
3. Após regularizar: `POST /establishments/{id}/subscription/sync` ou `GET /me`.

---

## 16. Funcionalidades ausentes e limitações

### 16.1 Situação por funcionalidade

| Funcionalidade | Estado atual | Limitação | Impacto no MVP |
|---|---|---|---|
| Cadastro, login, `/me`, contexto | **Disponível** | sem refresh token | baixo: novo login ao expirar |
| Produtos, mesas, cartões, comandas, itens | **Disponível** | sem alterar quantidade de item | baixo: remover e incluir de novo |
| Pagamento em dinheiro e fechamento | **Disponível** | — | nenhum |
| Dashboard | **Disponível** | só comandas fechadas; bruto e líquido de estornos confirmados; fuso do servidor | baixo |
| Solicitação de entrada e aprovação | **Disponível, exige ação do OWNER** | o OWNER precisa aprovar cada funcionário | nenhum |
| Conciliação do InfiniteTap | **Disponível, exige ação do OWNER** | confirmação manual após conferir o extrato | médio: operação manual |
| InfiniteTap | **Disponível, exige configuração** | conta InfinitePay por estabelecimento e chave de criptografia de documentos no servidor | alto sem a configuração |
| Assinatura (checkout, portal, sync) | **Disponível, exige configuração** | `STRIPE_PLANS`, chaves e webhook da Stripe por ambiente | alto: sem assinatura não há estabelecimento |
| Recuperação de senha | **Disponível, exige configuração** | `RESEND_API_KEY`; token copiado do e-mail | médio |
| Código do cartão por estabelecimento (V11) | **Disponível no código** | migration ainda não aplicada ao banco local nem à produção | alto até aplicar |
| Listagem e histórico de comandas | **Disponível** (`GET /order/history`) | sem os itens de cada pedido (só totais); período pela data de criação, no fuso do servidor | baixo |
| Gestão de funcionários (listar, remover vínculo, trocar papel) | **Disponível** (`/establishments/{id}/members`) | vínculo sem estado próprio nem data de associação; com vários OWNERs, a assinatura Stripe continua no cliente Stripe de quem pagou | baixo |
| Alterar a taxa de serviço do estabelecimento | **Disponível** (`/establishments/{id}/service-fee`) | vale para comandas novas; sem histórico das alterações | baixo |
| Perfil e troca de senha do usuário logado | **Disponível** (`PATCH /me`, `POST /me/password`) | só o nome é editável (troca de e-mail exige verificação, inexistente); a troca de senha encerra todas as sessões; exige a V14 | baixo |
| Estorno de pagamento confirmado | **Disponível, manual** (seção 7.9) | o CardOrder só registra: o estorno é feito em dinheiro ou no app/suporte InfinitePay e confirmado pelo OWNER (sem API de estorno do Tap); só comandas fechadas; dashboard mostra o faturamento bruto; exige a V13 | médio: operação manual |
| Consulta isolada da assinatura | **Ausente** | vem pelo `/me` ou pelo sync | nenhum |
| Refresh token e logout no servidor | **Ausente** | logout = apagar o token | baixo |
| Leitura da auditoria | **Ausente** | só `deviceIncidents` no detalhe do pagamento | baixo |
| Confirmação automática do Tap (webhook/consulta InfinitePay) | **Ausente** | a InfinitePay não oferece confirmação server-side para o Tap | — (por design) |
| Cancelar comanda (`CANCELED`) | **Disponível** (`POST /order/cancel/{orderId}`) | só comanda aberta sem pagamento confirmado nem tentativa em andamento; exige a V12 aplicada | baixo |
| Restringir a busca de estabelecimentos (convite) | **Ausente** | `GET /establishments` lista todos os ativos a qualquer autenticado | baixo (decisão de produto) |
| Cozinha (KDS), papel KITCHEN e notificações de pedido pronto | **Disponível** (seção 19) | exige a V15; notificação só dentro do app (sem push remoto); broker em memória (uma instância) | baixo |
| Impressão térmica dos tickets | **Ausente** (planejada) | o ticket já é um snapshot independente da tela | — |

### 16.2 Precisa validar

`JWT_EXPIRATION` e `STRIPE_PLANS` por ambiente; fuso do servidor (datas `LocalDateTime` e dashboard); casas da fração de segundos; conteúdo do e-mail de redefinição; tempo do webhook da Stripe; homologação do InfiniteTap em dispositivo real (nomes dos parâmetros da `result_url`, retorno de erro); regra do segundo estabelecimento.

---

## 17. Divergências conhecidas e PRECISA VALIDAR

1. **Mobile: hook de entrada.** `useJoinEstablishment` chama `GET /establishment-join-requests/establishment/{id}` para cada estabelecimento. A rota é só do OWNER e responde 403 para quem pede entrada. Use `GET /establishment-join-requests/me`.
2. **Mobile: consulta de papel WAITER.** O app chama `/establishment-join-requests/establishment/{id}/user/{userId}/waiter`, que não existe. A rota real é `/establishments/establishment/{id}/user/{userId}/waiter` (ou use o `role` do `/me`).
3. **Mobile: fechamento sem pagamento.** Fechar exige pagamentos que quitem o total (409 `BALANCE_DUE` caso contrário). O app precisa registrar os pagamentos (seção 7) antes de chamar `close`.
4. **Migrations pendentes nos bancos reais.** O código atual exige o Flyway ligado e as migrations V1–V14 aplicadas. No banco local, V12, V13 e V14 não estão aplicadas (a V11 provavelmente sim, mas não foi conferida). A produção ainda não tem baseline. Aplicar com backup e execução controlada.
5. **Mensagens legadas em inglês** em comanda e itens (`"Card not found"`, `"Table is already linked to another card."`…): use o `code`. As duas mensagens 404 do `GET /order/by-card` têm o mesmo `code` (`NOT_FOUND`); hoje só a `message` distingue cartão inexistente de cartão livre.
6. **Listagens com inativos:** `GET /tables/establishment/{id}` e `GET /card` incluem inativos; `GET /products` não. Intencional; filtre no Mobile onde necessário.
7. **Grafias legadas:** `estabilishment` no `POST /card`; `cardId` = código NFC no `POST /card`, mas UUID no `DELETE /card/{cardId}` e em `GET /tables/card/{cardId}`.
8. **`CLAUDE.md` desatualizado** (não alterado nesta tarefa): diz que o Tap não existe e que não há migrations. O código atual tem o Tap e o Flyway (V1–V14).
9. **Estorno da InfinitePay é manual.** Não há API de estorno documentada para o Tap: o lojista estorna no app ou no suporte InfinitePay e o OWNER confirma no CardOrder ([seção 7.9](#79-estornos-owner-ctx)). O provedor nunca confirma automaticamente.
10. **Troca de e-mail bloqueada** até existir verificação de e-mail ([seção 5.8](#58-perfil-e-senha--patch-me-e-post-mepassword-autenticado)).
11. **Assinatura Stripe e vários OWNERs.** A assinatura fica no cliente Stripe de quem pagou; o portal de outro OWNER do mesmo estabelecimento não mostra essa cobrança.
12. **Homologação externa pendente:** checkout, portal e webhook da Stripe em modo teste; InfinitePay Tap em dispositivo real (deep link, retorno e conciliação); e-mail de redefinição (Resend).
13. **Mobile desatualizado:** o app ainda não consome histórico, funcionários, taxa de serviço, cancelamento, estornos, perfil e troca de senha, nem os campos novos do resumo financeiro e do Dashboard.

---

## 18. Checklist oficial de integração

| Módulo | Endpoint | Método | Permissão | Tipo TS esperado | Estado da API | Integração Mobile |
|---|---|---|---|---|---|---|
| Auth | `/auth/register` | POST | Público | `RegisterRequest` → `RegisterResponse` | Disponível | NÃO AVALIADO |
| Auth | `/auth/login` | POST | Público | `LoginRequest` → `LoginResponse` | Disponível | NÃO AVALIADO |
| Auth | `/auth/forgot-password` | POST | Público | `ForgotPasswordRequest` → vazio | Disponível (exige Resend) | NÃO AVALIADO |
| Auth | `/auth/reset-password` | POST | Público | `ResetPasswordRequest` → vazio | Disponível | NÃO AVALIADO |
| Usuário | `/me` | GET | Autenticado | `MeResponse` | Disponível | NÃO AVALIADO |
| Usuário | `/me` | PATCH | Próprio | `UpdateProfileRequest` → `MeResponse` | Disponível | NÃO AVALIADO |
| Usuário | `/me/password` | POST | Próprio | `ChangePasswordRequest` → vazio (204) | Disponível (exige V14) | NÃO AVALIADO |
| Usuário | `/users/by-ids` | POST | OWNER | `UUID[]` → `UserSummary[]` | Disponível | NÃO AVALIADO |
| Estabelecimento | `/establishments` | POST | Autenticado + assinatura pendente | `CreateEstablishmentRequest` → `EstablishmentSummary` | Disponível | NÃO AVALIADO |
| Estabelecimento | `/establishments` | GET | Autenticado | `FindAllEstablishmentsResponse` | Disponível | NÃO AVALIADO |
| Estabelecimento | `/establishments/{id}` | GET | OWNER, WAITER | `EstablishmentSummary` | Disponível | NÃO AVALIADO |
| Estabelecimento | `/establishments/user/{userId}` | GET | Próprio | `EstablishmentByUser` | Legado | NÃO AVALIADO |
| Estabelecimento | `/establishments/{id}` | PUT | OWNER | `UpdateEstablishmentRequest` → `EstablishmentSummary` | Disponível | NÃO AVALIADO |
| Estabelecimento | `/establishments/{id}` | DELETE | OWNER | vazio (204) | Disponível | NÃO AVALIADO |
| Vínculo | `/establishments/{establishmentId}` | POST | OWNER | `AddUserToEstablishmentRequest` → `AddUserToEstablishmentResponse` | Legado (opcional) | NÃO AVALIADO |
| Vínculo | `/establishments/establishment/{establishmentId}/user/{userId}/waiter` | GET | Próprio ou OWNER | `boolean` | Disponível | NÃO AVALIADO |
| Funcionários | `/establishments/{establishmentId}/members` | GET | OWNER | `EstablishmentMember[]` | Disponível | NÃO AVALIADO |
| Funcionários | `/establishments/{establishmentId}/members/{userId}/role` | PATCH | OWNER | `UpdateMemberRoleRequest` → `EstablishmentMember` | Disponível | NÃO AVALIADO |
| Funcionários | `/establishments/{establishmentId}/members/{userId}` | DELETE | OWNER | vazio (204) | Disponível | NÃO AVALIADO |
| Estabelecimento | `/establishments/{establishmentId}/service-fee` | GET | OWNER, WAITER | `ServiceFeeConfig` | Disponível | NÃO AVALIADO |
| Estabelecimento | `/establishments/{establishmentId}/service-fee` | PUT | OWNER | `ServiceFeeConfigRequest` → `ServiceFeeConfig` | Disponível | NÃO AVALIADO |
| Solicitação | `/establishment-join-requests` | POST | Autenticado | `CreateJoinRequest` → `JoinRequestResponse` | Disponível | NÃO AVALIADO |
| Solicitação | `/establishment-join-requests/me` | GET | Próprio | `JoinRequestResponse[]` | Disponível | NÃO AVALIADO |
| Solicitação | `/establishment-join-requests/establishment/{establishmentId}` | GET | OWNER | `JoinRequestResponse[]` | Disponível | NÃO AVALIADO |
| Solicitação | `/establishment-join-requests/establishment/{establishmentId}/pending` | GET | OWNER | `JoinRequestResponse[]` | Disponível | NÃO AVALIADO |
| Solicitação | `/establishment-join-requests/{requestId}/status` | PATCH | OWNER | `UpdateJoinRequestStatus` → `JoinRequestResponse` | Disponível | NÃO AVALIADO |
| Solicitação | `/establishment-join-requests/{requestId}` | DELETE | Próprio | vazio (204) | Disponível | NÃO AVALIADO |
| Assinatura | `/stripe/checkout` | POST | Autenticado | `CheckoutRequest` → `UrlResponse` | Disponível (exige configuração) | NÃO AVALIADO |
| Assinatura | `/stripe/portal` | POST | Autenticado | vazio → `UrlResponse` | Disponível (exige configuração) | NÃO AVALIADO |
| Assinatura | `/establishments/{establishmentId}/subscription/sync` | POST | OWNER | vazio → `Subscription` | Disponível | NÃO AVALIADO |
| Assinatura | `/stripe/webhook` | POST | Interno | — | Interno (não usar) | NÃO AVALIADO |
| InfinitePay | `/establishments/{establishmentId}/infinitepay-config` | GET | OWNER | `InfinitePayConfigResponse` | Disponível | NÃO AVALIADO |
| InfinitePay | `/establishments/{establishmentId}/infinitepay-config` | PUT | OWNER | `InfinitePayConfigRequest` → `InfinitePayConfigResponse` | Disponível (exige chave de criptografia) | NÃO AVALIADO |
| InfinitePay | `/establishments/{establishmentId}/infinitepay-config` | DELETE | OWNER | vazio (204) | Disponível | NÃO AVALIADO |
| Produto | `/products` | GET | OWNER, WAITER | `ProductResponse[]` | Disponível | NÃO AVALIADO |
| Produto | `/products/{id}` | GET | OWNER, WAITER | `ProductResponse` | Disponível | NÃO AVALIADO |
| Produto | `/products` | POST | OWNER | `ProductRequest` → `ProductResponse` | Disponível | NÃO AVALIADO |
| Produto | `/products/batch` | POST | OWNER | `ProductRequest[]` → `ProductResponse[]` | Disponível | NÃO AVALIADO |
| Produto | `/products/{id}` | PUT | OWNER | `ProductRequest` → `ProductResponse` | Disponível | NÃO AVALIADO |
| Produto | `/products/{id}` | DELETE | OWNER | vazio (204) | Disponível | NÃO AVALIADO |
| Mesa | `/tables/establishment/{establishmentId}` | GET | OWNER, WAITER | `TableResponse[]` | Disponível | NÃO AVALIADO |
| Mesa | `/tables/{id}` | GET | OWNER, WAITER | `TableResponse` | Disponível | NÃO AVALIADO |
| Mesa | `/tables/card/{cardId}` | GET | OWNER, WAITER | `TableResponse` | Disponível | NÃO AVALIADO |
| Mesa | `/tables` | POST | OWNER | `CreateTableRequest` → `TableResponse` | Disponível | NÃO AVALIADO |
| Mesa | `/tables/{id}` | PUT | OWNER | `UpdateTableRequest` → `TableResponse` | Disponível | NÃO AVALIADO |
| Mesa | `/tables/{id}` | DELETE | OWNER | vazio (204) | Disponível | NÃO AVALIADO |
| Mesa | `/tables/{id}/card` | PATCH | — | `ApiError` (410) | Removida | NÃO AVALIADO |
| Cartão | `/card` | GET | OWNER | `CardResponse[]` | Disponível | NÃO AVALIADO |
| Cartão | `/card` | POST | OWNER | `CreateCardRequest` → `CardResponse` | Disponível (V11 pendente no banco) | NÃO AVALIADO |
| Cartão | `/card/{cardId}` | DELETE | OWNER | vazio (204) | Disponível | NÃO AVALIADO |
| Comanda | `/order/by-card/{cardCode}` | GET | OWNER, WAITER | `OrderView` | Disponível | NÃO AVALIADO |
| Comanda | `/order/by-card/{cardCode}` | POST | OWNER, WAITER | `CreateOrderRequest` → `CreateOrderResponse` | Disponível | NÃO AVALIADO |
| Comanda | `/order/items` | POST | OWNER, WAITER | `AddItemsRequest` → `OrderView` | Disponível | NÃO AVALIADO |
| Comanda | `/order/items/{itemId}` | DELETE | OWNER, WAITER | vazio (204) | Disponível | NÃO AVALIADO |
| Comanda | `/order/close/{orderId}` | POST | OWNER, WAITER | vazio (204) | Disponível | NÃO AVALIADO |
| Comanda | `/order/cancel/{orderId}` | POST | OWNER, WAITER | `CancelOrderRequest` → `OrderCancellation` | Disponível (exige V12) | NÃO AVALIADO |
| Comanda | `/order/history` | GET | OWNER, WAITER | `OrderHistoryQuery` → `OrderHistoryPage` | Disponível | NÃO AVALIADO |
| Financeiro | `/order/{orderId}/payments` | GET | OWNER, WAITER | `OrderFinancialSummary` | Disponível | NÃO AVALIADO |
| Financeiro | `/order/{orderId}/payments/cash` | POST | OWNER, WAITER | `CashPaymentRequest` → `OrderFinancialSummary` | Disponível | NÃO AVALIADO |
| Financeiro | `/order/{orderId}/service-fee-waiver` | PUT | OWNER | `ServiceFeeWaiverRequest` → `OrderFinancialSummary` | Disponível | NÃO AVALIADO |
| Estorno | `/order/{orderId}/payments/{paymentId}/refunds` | POST | OWNER | `RefundRequest` → `Refund` | Disponível (exige V13) | NÃO AVALIADO |
| Estorno | `/order/{orderId}/payments/{paymentId}/refunds` | GET | OWNER | `Refund[]` | Disponível (exige V13) | NÃO AVALIADO |
| Estorno | `/order/{orderId}/refunds` | GET | OWNER | `Refund[]` | Disponível (exige V13) | NÃO AVALIADO |
| Estorno | `/order/{orderId}/refunds/{refundId}/confirm` | POST | OWNER | `ConfirmRefundRequest` → `Refund` | Disponível (exige V13) | NÃO AVALIADO |
| Estorno | `/order/{orderId}/refunds/{refundId}/fail` | POST | OWNER | `FailRefundRequest` → `Refund` | Disponível (exige V13) | NÃO AVALIADO |
| Estorno | `/order/{orderId}/refunds/{refundId}/cancel` | POST | OWNER | `ReasonRequest` → `Refund` | Disponível (exige V13) | NÃO AVALIADO |
| InfiniteTap | `/order/{orderId}/payments/infinitepay-tap/start` | POST | OWNER | `TapStartRequest` → `TapStartResponse` | Disponível (exige configuração) | NÃO AVALIADO |
| InfiniteTap | `/order/{orderId}/payments/{paymentId}/device-report` | POST | OWNER | `TapDeviceReportRequest` → `OrderFinancialSummary` | Disponível | NÃO AVALIADO |
| InfiniteTap | `/order/{orderId}/payments/{paymentId}/confirm` | POST | OWNER | vazio → `OrderFinancialSummary` | Disponível | NÃO AVALIADO |
| InfiniteTap | `/order/{orderId}/payments/{paymentId}/reject` | POST | OWNER | `ReasonRequest` → `OrderFinancialSummary` | Disponível | NÃO AVALIADO |
| InfiniteTap | `/order/{orderId}/payments/{paymentId}/cancel` | POST | OWNER | `ReasonRequest` → `OrderFinancialSummary` | Disponível | NÃO AVALIADO |
| InfiniteTap | `/order/{orderId}/payments/{paymentId}` | GET | OWNER | `OrderPayment` | Disponível | NÃO AVALIADO |
| InfiniteTap | `/order/{orderId}/payments/infinitepay-tap` | POST | — | `ApiError` (410) | Removida | NÃO AVALIADO |
| Dashboard | `/dashboard/establishment/{establishmentId}` | GET | OWNER | `DashboardResponse` | Disponível | NÃO AVALIADO |

---

## 19. Cozinha, notificações e tempo real

Resumo para o Mobile. O contrato completo (tipos, erros, reconexão, limitações e impressão futura) está em **[kitchen-realtime.md](kitchen-realtime.md)**.

### 19.1 Fluxo

1. O OWNER cria a cozinha: `POST /establishments/{establishmentId}/kitchen`. Ela é única; a segunda tentativa responde 409 `KITCHEN_ALREADY_EXISTS`.
2. O OWNER atribui o papel `KITCHEN` em `PATCH /establishments/{establishmentId}/members/{userId}/role`.
3. O garçom inclui itens normalmente (`POST /order/items`, agora com `items[].notes` opcional). Cada inclusão gera um ticket só com os itens daquele envio. Sem cozinha, nada muda.
4. A cozinha (OWNER ou KITCHEN) assina `/topic/establishments/{establishmentId}/kitchen`, recebe `TICKET_CREATED` e opera pela API: `PATCH .../kitchen/tickets/{ticketId}/status` com `IN_PREPARATION` ou `READY`.
5. No READY, o servidor cria a notificação `ORDER_READY` para quem enviou o ticket e a publica em `/user/queue/notifications` depois do commit.
6. O garçom vê o indicador de não lidas (`GET /notifications/unread-count`), abre a notificação e localiza a comanda por `cardCode` (`GET /order/by-card/{cardCode}`). Depois marca a notificação como lida em `POST /notifications/{id}/read`.

### 19.2 Conexão

- `ws(s)://<host>/ws` com STOMP. O JWT vai em `connectHeaders: { Authorization: 'Bearer <token>' }`, nunca na URL.
- Uma recusa gera um frame `ERROR` com o código no header `message` (`TOKEN_MISSING`, `TOKEN_INVALID`, `TOKEN_EXPIRED`, `USER_INACTIVE`, `PERMISSION_DENIED`, `DESTINATION_NOT_ALLOWED`, `SEND_NOT_ALLOWED`) e o fechamento da conexão.
- A cada reconexão, o cliente refaz as inscrições e busca o estado pela API. Os eventos trazem o objeto completo e são mesclados por `id`.

### 19.3 Rotas

| Método | Rota | Permissão | Ctx |
|---|---|---|---|
| POST | `/establishments/{establishmentId}/kitchen` | OWNER (assinatura operacional) | — |
| GET | `/establishments/{establishmentId}/kitchen` | OWNER, WAITER, KITCHEN | — |
| GET | `/establishments/{establishmentId}/kitchen/tickets` | OWNER, KITCHEN | — |
| GET | `/establishments/{establishmentId}/kitchen/tickets/{ticketId}` | OWNER, KITCHEN | — |
| PATCH | `/establishments/{establishmentId}/kitchen/tickets/{ticketId}/status` | OWNER, KITCHEN | — |
| GET | `/notifications` | próprio usuário | Sim |
| GET | `/notifications/unread-count` | próprio usuário | Sim |
| POST | `/notifications/{notificationId}/read` | próprio usuário | Sim |
| POST | `/notifications/read-all` | próprio usuário | Sim |
