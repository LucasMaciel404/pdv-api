# CardOrder API — referência completa para o Mobile

Documento gerado por auditoria do código do Backend (pdv-api), sem alterar código.

- Base auditada: branch `feat/backend-mobile-contracts`, HEAD `63175c4` (contém a T9 `d49d5c5` e os ajustes de contratos/dashboard, já commitados). A única alteração local não commitada é um comentário em `application.properties`, sem efeito na API.
- Detalhes do módulo financeiro: [payments-api.md](payments-api.md). Resumo dos contratos do MVP: [mobile-api.md](mobile-api.md).
- Swagger da instância em execução: `GET /swagger-ui/index.html` (público).
- **PRECISA VALIDAR** marca o que não foi possível confirmar só pelo código ou pelos testes.
- Todos os IDs, e-mails e valores dos exemplos são **fictícios**.

---

## 1. Convenções gerais

| Tema | Regra |
|---|---|
| Base URL | `http://<host>:8080` (porta configurável por `PORT`). Sem prefixo de versão. |
| Autenticação | `Authorization: Bearer <jwt>` em toda rota, exceto as públicas (seção 3). |
| Contexto do estabelecimento | Header `X-Establishment-Id` nas rotas listadas na seção 4. |
| Corpo | JSON (`Content-Type: application/json`). |
| Dinheiro | Número JSON em **reais**, com 2 casas (`27.50`), tipo `BigDecimal` no Java. **Não** é em centavos. A única exceção é `amountInCents` (inteiro) na resposta do início do InfiniteTap, feito para o deep link. Na entrada, os campos com `@Digits(integer = 10, fraction = 2)` recusam mais de 2 casas (400). |
| Percentual | Número de 0 a 100 com 2 casas (`10.00` = 10%). |
| UUID | String no formato `xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx`. |
| `LocalDateTime` | String ISO-8601 **sem fuso** (`2026-11-28T14:31:00.123456`), no relógio do servidor. Campos: `createdAt`/`closedAt` de comanda, produto, mesa, cartão, estabelecimento e usuário. PRECISA VALIDAR: a quantidade de casas da fração varia (0 a 6). |
| `Instant` | String ISO-8601 em UTC com `Z` (`2026-11-28T17:31:36.123Z`). Campos: pagamentos, assinatura (`graceEndsAt`, `currentPeriodEnd`), configuração InfinitePay e incidentes. |
| Enums | Strings em maiúsculas (seção 7). |
| `null` | Os campos anuláveis vêm como `null`; nenhum campo é omitido do JSON. |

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

- `code` é estável e deve ser usado pelo Mobile; `message` é texto para exibição (há mensagens em português e algumas antigas em inglês).
- `fields` só é preenchido em `VALIDATION_ERROR`: `[{ "field": "price", "message": "..." }]`. O texto de `message` vem do Bean Validation e depende do idioma da JVM do servidor; use `field` para associar o erro ao campo.
- Erros sem código próprio recebem um código genérico pelo status: 400 `BAD_REQUEST`, 401 `UNAUTHENTICATED`, 403 `PERMISSION_DENIED`, 404 `NOT_FOUND`, 405 `METHOD_NOT_ALLOWED`, 409 `CONFLICT`, 415 `UNSUPPORTED_MEDIA_TYPE`, 429 `RATE_LIMITED`, 5xx `INTERNAL_ERROR`.

### 1.2 Códigos de erro de autenticação

| Situação | Status | `code` |
|---|---|---|
| Rota protegida sem header `Authorization` | 401 | `TOKEN_MISSING` |
| Token malformado, assinatura inválida ou usuário inexistente | 401 | `TOKEN_INVALID` |
| Token expirado | 401 | `TOKEN_EXPIRED` |
| Usuário inativo (token válido) | 403 | `USER_INACTIVE` |
| Login com e-mail ou senha errados | 401 | `INVALID_CREDENTIALS` |
| Muitas tentativas de login | 429 | `RATE_LIMITED` (+ header `Retry-After`) |
| Autenticado, mas sem permissão | 403 | `PERMISSION_DENIED` ou código específico |

---

## 2. Inventário completo das rotas (61)

Legenda de permissão: **Público**, **Autenticado** (qualquer usuário com JWT válido), **OWNER**/**WAITER** (papel no estabelecimento resolvido), **Próprio** (só sobre o próprio usuário). "Ctx" = aceita `X-Establishment-Id`. "Op" = exige assinatura operacional (`OPERATIONAL` ou `GRACE`; senão 403 `SUBSCRIPTION_INACTIVE`).

| Módulo | Método | Endpoint | Auth | Permissão | Ctx | Op | Descrição |
|---|---|---|---|---|---|---|---|
| Auth | POST | `/auth/register` | Não | Público | — | — | Cadastro de usuário |
| Auth | POST | `/auth/login` | Não | Público | — | — | Login, devolve JWT |
| Auth | POST | `/auth/forgot-password` | Não | Público | — | — | Envia e-mail com token de redefinição |
| Auth | POST | `/auth/reset-password` | Não | Público | — | — | Redefine a senha com o token |
| Usuário | GET | `/me` | Sim | Autenticado | — | — | Usuário, vínculos e assinaturas |
| Usuário | POST | `/users/by-ids` | Sim | OWNER | Sim | — | Nomes/e-mails de usuários ligados ao estabelecimento |
| Estabelecimento | POST | `/establishments` | Sim | Autenticado com assinatura pendente operacional | — | — | Cria estabelecimento e vínculo OWNER (201) |
| Estabelecimento | GET | `/establishments` | Sim | Autenticado | — | — | Estabelecimentos **ativos** (busca para pedir entrada) |
| Estabelecimento | GET | `/establishments/{id}` | Sim | OWNER, WAITER (vínculo) | — | — | Dados básicos de um estabelecimento |
| Estabelecimento | GET | `/establishments/user/{userId}` | Sim | Próprio | Sim | — | Um vínculo do próprio usuário (contrato legado) |
| Estabelecimento | PUT | `/establishments/{id}` | Sim | OWNER | — | — | Altera nome e `active` |
| Estabelecimento | DELETE | `/establishments/{id}` | Sim | OWNER | — | — | Desativa (`active=false`) |
| Vínculo | POST | `/establishments/{establishmentId}` | Sim | OWNER | — | — | Confirma vínculo WAITER (após aceite) |
| Vínculo | GET | `/establishments/establishment/{establishmentId}/user/{userId}/waiter` | Sim | Próprio ou OWNER | — | — | `true` se o usuário é WAITER ali |
| Solicitação | POST | `/establishment-join-requests` | Sim | Autenticado | — | — | Pede entrada como funcionário |
| Solicitação | GET | `/establishment-join-requests/me` | Sim | Próprio | — | — | Solicitações do usuário |
| Solicitação | GET | `/establishment-join-requests/establishment/{establishmentId}` | Sim | OWNER | — | — | Todas as solicitações do estabelecimento |
| Solicitação | GET | `/establishment-join-requests/establishment/{establishmentId}/pending` | Sim | OWNER | — | — | Só as pendentes |
| Solicitação | PATCH | `/establishment-join-requests/{requestId}/status` | Sim | OWNER | — | — | Aceita ou recusa (aceite cria WAITER) |
| Solicitação | DELETE | `/establishment-join-requests/{requestId}` | Sim | Próprio | — | — | Cancela a própria pendente |
| Assinatura | POST | `/stripe/checkout` | Sim | Autenticado (OWNER se informar estabelecimento) | — | — | URL do checkout Stripe |
| Assinatura | POST | `/stripe/portal` | Sim | Autenticado | — | — | URL do portal do cliente Stripe |
| Assinatura | POST | `/establishments/{establishmentId}/subscription/sync` | Sim | OWNER | — | — | Reconsulta a Stripe e devolve o estado |
| Assinatura | POST | `/stripe/webhook` | Não | **Interno** (Stripe, assinatura verificada) | — | — | Não usar no Mobile |
| InfinitePay | GET | `/establishments/{establishmentId}/infinitepay-config` | Sim | OWNER | — | — | Conta InfinitePay ativa (documento mascarado) |
| InfinitePay | PUT | `/establishments/{establishmentId}/infinitepay-config` | Sim | OWNER | — | — | Cria/atualiza a conta |
| InfinitePay | DELETE | `/establishments/{establishmentId}/infinitepay-config` | Sim | OWNER | — | — | Desativa a conta |
| Produto | GET | `/products` | Sim | OWNER, WAITER | Sim | — | Produtos **ativos** do contexto |
| Produto | GET | `/products/{id}` | Sim | OWNER, WAITER | Sim | — | Um produto ativo |
| Produto | POST | `/products` | Sim | OWNER (do `establishment` do corpo) | — | Sim | Cria produto |
| Produto | POST | `/products/batch` | Sim | OWNER (do `establishment` do corpo) | — | Sim | Cria vários |
| Produto | PUT | `/products/{id}` | Sim | OWNER (do `establishment` do corpo) | — | Sim | Altera produto ativo |
| Produto | DELETE | `/products/{id}` | Sim | OWNER | Sim | Sim | Desativa |
| Mesa | GET | `/tables/establishment/{establishmentId}` | Sim | OWNER, WAITER | — | — | Mesas com ocupação |
| Mesa | GET | `/tables/{id}` | Sim | OWNER, WAITER | — | — | Uma mesa |
| Mesa | GET | `/tables/card/{cardId}` | Sim | OWNER, WAITER | — | — | Mesa da comanda aberta do cartão |
| Mesa | POST | `/tables` | Sim | OWNER | — | Sim | Cria (ou reativa) mesa |
| Mesa | PUT | `/tables/{id}` | Sim | OWNER | — | Sim | Altera o número |
| Mesa | DELETE | `/tables/{id}` | Sim | OWNER | — | Sim | Desativa |
| Mesa | PATCH | `/tables/{id}/card` | Sim | — | — | — | **Removida**: sempre 410 |
| Cartão | GET | `/card` | Sim | OWNER | Sim | — | Cartões do contexto |
| Cartão | POST | `/card` | Sim | OWNER (do `estabilishment` do corpo) | — | Sim | Cadastra (ou reativa) cartão |
| Cartão | DELETE | `/card/{cardId}` | Sim | OWNER | Sim | Sim | Desativa |
| Comanda | GET | `/order/by-card/{cardCode}` | Sim | OWNER, WAITER | Sim | — | Comanda aberta do cartão |
| Comanda | POST | `/order/by-card/{cardCode}` | Sim | OWNER, WAITER | Sim | Sim | Abre comanda vazia |
| Comanda | POST | `/order/items` | Sim | OWNER, WAITER | Sim | Sim | Inclui itens (abre a comanda se preciso) |
| Comanda | DELETE | `/order/items/{itemId}` | Sim | OWNER, WAITER | Sim | — | Remove item (auditado) |
| Comanda | POST | `/order/close/{orderId}` | Sim | OWNER, WAITER | Sim | — | Fecha com saldo zero |
| Financeiro | GET | `/order/{orderId}/payments` | Sim | OWNER, WAITER | Sim | — | Resumo financeiro |
| Financeiro | POST | `/order/{orderId}/payments/cash` | Sim | OWNER, WAITER | Sim | — | Pagamento em dinheiro |
| Financeiro | PUT | `/order/{orderId}/service-fee-waiver` | Sim | OWNER | Sim | — | Dispensa/restaura a taxa |
| InfiniteTap | POST | `/order/{orderId}/payments/infinitepay-tap/start` | Sim | OWNER | Sim | — | Inicia tentativa (PENDING) |
| InfiniteTap | POST | `/order/{orderId}/payments/{paymentId}/device-report` | Sim | OWNER | Sim | — | Retorno do app InfinitePay |
| InfiniteTap | POST | `/order/{orderId}/payments/{paymentId}/confirm` | Sim | OWNER | Sim | — | Conciliação: confirma |
| InfiniteTap | POST | `/order/{orderId}/payments/{paymentId}/reject` | Sim | OWNER | Sim | — | Conciliação: recusa |
| InfiniteTap | POST | `/order/{orderId}/payments/{paymentId}/cancel` | Sim | OWNER | Sim | — | Cancela tentativa PENDING |
| InfiniteTap | GET | `/order/{orderId}/payments/{paymentId}` | Sim | OWNER | Sim | — | Detalhe do pagamento |
| InfiniteTap | POST | `/order/{orderId}/payments/infinitepay-tap` | Sim | — | — | — | **Removida**: sempre 410 |
| Dashboard | GET | `/dashboard/establishment/{establishmentId}` | Sim | OWNER (estabelecimento ativo) | — | — | Indicadores de vendas |
| Docs | GET | `/swagger-ui/index.html`, `/v3/api-docs` | Não | Público | — | — | Documentação OpenAPI |

**Uso interno ou administrativo (não usar no Mobile):** `POST /stripe/webhook` (chamado pela Stripe com a assinatura `Stripe-Signature`). `GET /establishments` lista os estabelecimentos ativos para qualquer usuário autenticado, por ser a busca do fluxo de entrada (seção 11).

**Não implementado** (não existe rota): listagem de comandas abertas ou fechadas, histórico de comandas, listagem de funcionários (há apenas `POST /users/by-ids`), remoção de vínculo de funcionário, troca de papel, alteração da taxa de serviço do estabelecimento, alteração de perfil e senha do usuário logado, estorno de pagamento confirmado, consulta isolada da assinatura (vem pelo `/me`), refresh token e logout no servidor.

---

## 3. Autenticação

### 3.1 Cadastro — `POST /auth/register` (público)

Body (`RegisterUserRequest`):

| Campo | Tipo | Obrigatório | Regras |
|---|---|---|---|
| `name` | string | sim | não vazio, máx. 100 |
| `email` | string | sim | e-mail válido, máx. 100, único |
| `password` | string | sim | mín. 6 |
| `role` | string | não | **ignorado**; todo cadastro recebe `USER` |

Resposta **201** (`RegisterUserResponse`):

```json
{ "id": "00000000-0000-4000-8000-000000000001", "name": "Ana Exemplo", "email": "ana@exemplo.com",
  "role": "USER", "active": true, "createdAt": "2026-11-28T10:00:00.123" }
```

Erros: 400 `VALIDATION_ERROR`; 409 `EMAIL_ALREADY_REGISTERED`; 502 `STRIPE_UNAVAILABLE` se a criação do cliente na Stripe falhar (o cadastro cria um cliente Stripe de forma síncrona; nada é gravado e o usuário pode tentar de novo).

Efeito no banco: cria `users` (senha com BCrypt, `role=USER`, `stripeCustomerId`).

### 3.2 Login — `POST /auth/login` (público)

Body: `{ "email": "ana@exemplo.com", "password": "******" }` (`email` válido e `password` obrigatórios).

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

- `user.role` é o papel **global legado** (normalmente `USER`); **não** é o papel no estabelecimento. Use `/me`.
- `user.subscriptionActive`: legado; `true` se o usuário for OWNER de algum estabelecimento com assinatura operacional. `subscriptionId`/`subscriptionDate` são colunas antigas, apenas informativas. A fonte de verdade da assinatura é o `/me`.
- Erros: 400 `VALIDATION_ERROR`; 401 `INVALID_CREDENTIALS`; 403 `USER_INACTIVE`; 429 `RATE_LIMITED`.
- **Rate limit**: por IP, cada `POST /auth/login` (com ou sem sucesso) consome uma tentativa; padrão 5 por janela de 60 s (`LOGIN_RATE_LIMIT_MAX_ATTEMPTS`/`_WINDOW_SECONDS`). Header `X-RateLimit-Remaining` em toda resposta do login e `Retry-After` (segundos) no 429. Se o Redis estiver fora, o login segue sem limite.

### 3.3 JWT

- HS256, `subject` = e-mail, `iat` e `exp`. **Não** carrega papel nem estabelecimento.
- Expiração: `JWT_EXPIRATION` em milissegundos, sem valor padrão no código. PRECISA VALIDAR o valor em cada ambiente.
- Não há refresh token: ao receber 401 `TOKEN_EXPIRED` ou `TOKEN_INVALID`, o Mobile deve apagar o token do AsyncStorage e voltar ao login.
- Envio: `Authorization: Bearer <jwt>` (um interceptor do Axios). Um token inválido enviado para uma rota pública (como o login) é ignorado, sem erro.

### 3.4 Recuperação de senha

- `POST /auth/forgot-password` `{ "email" }` → **200** sem corpo. Gera token (UUID) válido por 30 minutos e envia por e-mail (Resend). Responde **200** mesmo para e-mail não cadastrado (não revela quais e-mails existem); só envia o token se o usuário existir.
- `POST /auth/reset-password` `{ "token", "newPassword" }` (`newPassword` mín. 6) → **200** sem corpo. Erros 400: token inválido, já usado ou expirado (código `BAD_REQUEST`, distinguir pela `message`).
- PRECISA VALIDAR: conteúdo e link do e-mail (o token vai no corpo do e-mail; o Mobile precisa de uma tela que receba o token).

---

## 4. Contexto do estabelecimento (`X-Establishment-Id`)

O servidor resolve o estabelecimento a partir do usuário do token; papéis e vínculos nunca vêm do cliente.

**Rotas que leem o header** (sem estabelecimento no path ou no corpo): `GET /card`, `DELETE /card/{cardId}`, `GET /products`, `GET /products/{id}`, `DELETE /products/{id}`, todas as rotas `/order/**` (comanda, itens, fechamento, pagamentos, InfiniteTap, dispensa de taxa), `GET /establishments/user/{userId}` e `POST /users/by-ids`.

**Rotas que não leem o header** (o estabelecimento vem do path ou do corpo, e o vínculo é conferido com ele): `/tables/**`, `POST /card` (`estabilishment`), `POST/PUT /products` e `/products/batch` (`establishment`), `/establishments/{id}/**`, `/establishment-join-requests/**`, `/dashboard/**`, `/stripe/**`, `/me`, `/auth/**`.

Resolução nas rotas com header:

| Situação | Resultado |
|---|---|
| Header com UUID de um vínculo do usuário | usa esse vínculo |
| Header com UUID de estabelecimento sem vínculo do usuário | 403 `MEMBERSHIP_REQUIRED` |
| Header com valor que não é UUID | 400 `INVALID_ESTABLISHMENT_ID` |
| Sem header, um único vínculo | usa esse vínculo |
| Sem header, vários vínculos | 400 `ESTABLISHMENT_CONTEXT_REQUIRED` |
| Sem header, nenhum vínculo | 403 `MEMBERSHIP_REQUIRED` |

Recomendação para o Mobile: guardar o `establishmentId` ativo (escolhido a partir do `/me`) no contexto/AsyncStorage e **sempre** enviar o header nas rotas acima. Para trocar de estabelecimento, basta trocar o valor salvo e recarregar os dados; não há chamada de servidor para isso. O header não muda as rotas que recebem o estabelecimento no path ou no corpo.

O resolvedor **não** recusa estabelecimento inativo; algumas operações (mesas, dashboard) recusam com 403 "Estabelecimento inativo".

---

## 5. Contratos por módulo

### 5.1 `/me` (autenticado)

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

- `establishments`: um item por vínculo, ordenado por nome. Lista vazia se o usuário não tem vínculo.
- `subscription.access`: `OPERATIONAL` (Stripe `active`/`trialing`), `GRACE` (`past_due` há menos de 7 dias; `graceEndsAt` = fim da carência), `RESTRICTED` (qualquer outro status, sem assinatura `stripeStatus: "none"`, ou migrada sem sincronização `"unverified"`).
- `pendingSubscription`: assinatura paga antes de existir estabelecimento (ainda não associada). Só o primeiro `POST /establishments` a consome.
- Nunca traz senha, `stripeCustomerId` ou dados de cobrança.

Erros: 401/403 de autenticação.

### 5.2 Estabelecimentos

**`POST /establishments`** (autenticado). O corpo é lido como a entidade `Establishment`; o servidor só usa:

| Campo | Tipo | Obrigatório | Regras |
|---|---|---|---|
| `name` | string | sim | não vazio, máx. 150 |
| `defaultServiceFeePercentage` | number | não | 0 a 100, até 2 casas; ausente/null = 0 |

`id`, `active` e demais campos enviados são ignorados (`active` = true). Corpo inválido → 400 `VALIDATION_ERROR`.

- Pré-requisito: o usuário precisa ter uma **assinatura pendente operacional** (checkout feito sem estabelecimento). Sem ela: **403** `SUBSCRIPTION_REQUIRED`.
- Resposta **201** `CreateEstablishmentResponse`: `{ "id", "name", "active", "createdAt" }`.
- Efeitos: cria o estabelecimento, o vínculo `OWNER` do usuário e associa a assinatura pendente ao estabelecimento.

**`GET /establishments`** → 200 `{ "establishments": [ { "id", "name", "active", "createdAt" } ] }`: **todos** os estabelecimentos do sistema, sem filtro (usado na busca para pedir entrada). **`GET /establishments/{id}`** → 200 `{ "id", "name", "active", "createdAt" }`; id inexistente → **500** (exceção não mapeada; PRECISA VALIDAR/corrigir).

**`GET /establishments/user/{userId}`** (só `userId` = usuário do token; outro → 403). Com header: o vínculo daquele estabelecimento; sem header e 1 vínculo: ele; vários: 400 `ESTABLISHMENT_CONTEXT_REQUIRED`; nenhum: 404. Resposta 200 `{ "id", "name", "active", "createdAt", "role" }`. Prefira o `/me`.

**`PUT /establishments/{id}`** (OWNER) body `{ "name": "Novo nome", "active": true }`: `name` obrigatório (não vazio, máx. 150); `active` opcional, ausente mantém o valor atual. **Não** altera a taxa de serviço. Resposta 200 `{ "id", "name", "active", "createdAt" }`; corpo inválido → 400.

**`DELETE /establishments/{id}`** (OWNER) → 204; só `active=false`.

**`POST /establishments/{establishmentId}`** (OWNER) — confirmação de vínculo, contrato legado:

```json
{ "userId": "00000000-0000-4000-8000-000000000002", "role": "WAITER" }
```

- `role=WAITER`: exige solicitação **ACCEPTED** do usuário (senão 409). Como o aceite já cria o vínculo, a chamada só confirma (idempotente). Vínculo existente com outro papel: 409.
- `role=OWNER`: aceito só para o próprio OWNER (confirmação); para outro usuário, 403.
- Outro papel: 400. Usuário inexistente: 404.
- Resposta 200 `{ "id", "userId", "establishmentId", "role" }`.
- Com o fluxo atual, esta chamada é **opcional**: aprovar a solicitação já basta.

**`GET /establishments/establishment/{establishmentId}/user/{userId}/waiter`** → 200 `true`/`false`. Só o próprio usuário (`userId` = token) ou o OWNER do estabelecimento; os demais recebem 403.

### 5.3 Solicitações de entrada

| Rota | Corpo | Resposta | Regras e erros |
|---|---|---|---|
| `POST /establishment-join-requests` | `{ "establishmentId": "uuid" }` (`userId` é ignorado: vale o usuário do token) | 201 `JoinRequestResponse` | 400 sem estabelecimento; 404 estabelecimento inexistente; 409 `ALREADY_MEMBER`, `JOIN_REQUEST_PENDING_EXISTS` |
| `GET /establishment-join-requests/me` | — | 200 lista | só as do usuário |
| `GET /establishment-join-requests/establishment/{id}` | — | 200 lista | OWNER; 403 para outros |
| `GET /establishment-join-requests/establishment/{id}/pending` | — | 200 lista | OWNER |
| `PATCH /establishment-join-requests/{requestId}/status` | `{ "status": "ACCEPTED" }` ou `"REJECTED"` | 200 `JoinRequestResponse` | OWNER do estabelecimento da solicitação. `PENDING`/null → 400. Repetir a mesma decisão é idempotente (e garante o vínculo no aceite). Mudar uma decisão já tomada → 409 `JOIN_REQUEST_ALREADY_DECIDED`. Aceite cria o vínculo WAITER |
| `DELETE /establishment-join-requests/{requestId}` | — | 204 | só o autor; não pendente → 409 `JOIN_REQUEST_NOT_PENDING`; de outro usuário → 404 |

`JoinRequestResponse`: `{ "id", "establishmentId", "userId", "status" }` (`PENDING` / `ACCEPTED` / `REJECTED`). Não traz o nome do estabelecimento: combine com `GET /establishments`. Para nomes de solicitantes, o OWNER usa `POST /users/by-ids`.

### 5.4 Usuários — `POST /users/by-ids` (OWNER, Ctx)

Body: array de UUIDs `["uuid", "uuid"]`. Resposta 200 `[{ "id", "name", "email" }]`, só de usuários com solicitação ou vínculo no estabelecimento do contexto; os demais ids são omitidos. WAITER → 403.

### 5.5 Assinatura (Stripe)

**`POST /stripe/checkout`** (autenticado):

```json
{ "plan": "MONTHLY", "establishmentId": "00000000-0000-4000-8000-0000000000a1" }
```

| Campo | Regras |
|---|---|
| `plan` | código do plano na lista permitida do servidor (`STRIPE_PLANS`). PRECISA VALIDAR quais códigos existem em cada ambiente |
| `priceId` | contrato antigo; aceito só se estiver na lista permitida |
| `establishmentId` | com ele: exige OWNER. Sem ele: usa o único estabelecimento OWNER; com vários: 400 `ESTABLISHMENT_CONTEXT_REQUIRED`; sem nenhum: a assinatura nasce **pendente** |

Resposta 200 `{ "url": "https://checkout.stripe.com/..." }`: abrir no navegador. Retorno ao app: `cardorder://success` ou `cardorder://cancel`. O estado só muda quando o webhook da Stripe chega; o deep link de retorno **não** confirma a assinatura: consulte o `/me` (ou `.../subscription/sync`).

Erros: 400 `PLAN_NOT_ALLOWED`; 409 `SUBSCRIPTION_ALREADY_ACTIVE`, `STRIPE_CUSTOMER_MISSING`; 403 se não for OWNER do estabelecimento informado.

**`POST /stripe/portal`** (autenticado) → 200 `{ "url" }` do portal do cliente (retorno `cardorder://(tabs)`). Usuário sem cliente Stripe → 409 `STRIPE_CUSTOMER_MISSING`; falha da Stripe → 502 `STRIPE_UNAVAILABLE`.

**`POST /establishments/{establishmentId}/subscription/sync`** (OWNER) → 200 `{ "access", "stripeStatus", "graceEndsAt", "currentPeriodEnd" }`. Erros: 404 `SUBSCRIPTION_NOT_FOUND`; 502 `STRIPE_UNAVAILABLE`.

**Efeito da assinatura** (`RESTRICTED`): bloqueia abrir comanda, incluir itens e criar/alterar/desativar produtos, mesas e cartões (403 `SUBSCRIPTION_INACTIVE`). Continuam liberados: consultas, dashboard, pagamentos, remoção de item, fechamento e a própria cobrança.

### 5.6 Configuração InfinitePay (OWNER)

- `GET /establishments/{id}/infinitepay-config` → 200 `InfinitePayConfigResponse` ou 404 `INFINITEPAY_NOT_CONFIGURED`.
- `PUT /establishments/{id}/infinitepay-config` body `{ "handle": "meu_bar", "docNumber": "00.000.000/0000-00" }`:
  - `handle`: obrigatório, máx. 100, `[A-Za-z0-9_.-]+`;
  - `docNumber`: obrigatório, máx. 20, `[0-9./-]+`, com 11 (CPF) ou 14 (CNPJ) dígitos depois de remover a pontuação, senão 400 `INFINITEPAY_INVALID_DOC_NUMBER`.
  - Resposta 200. O documento é guardado criptografado.
  - Erros: 409 `INFINITEPAY_CONFIG_CONFLICT` (criação simultânea); 503 `DOCUMENT_ENCRYPTION_UNAVAILABLE` (servidor sem chave).
- `DELETE /establishments/{id}/infinitepay-config` → 204 (desativa) ou 404.

```json
{ "id": "…", "establishmentId": "…", "handle": "meu_bar", "docNumberMasked": "**********0144",
  "active": true, "updatedByName": "Ana Exemplo", "createdAt": "…Z", "updatedAt": "…Z" }
```

Sem configuração ativa, o início do InfiniteTap responde 409 `INFINITEPAY_NOT_CONFIGURED`.

### 5.7 Produtos

`ProductRequest` (POST, PUT e cada item do batch):

| Campo | Tipo | Obrigatório | Regras |
|---|---|---|---|
| `name` | string | sim | não vazio |
| `price` | number (reais) | sim | > 0 |
| `establishment` | uuid | sim | o OWNER precisa ter vínculo OWNER com ele |
| `description` | string | não | |
| `category` | string | não | texto livre |

`ProductResponse`: `{ "id", "name", "description", "category", "price", "active", "createdAt", "establishmentId" }`.

| Rota | Sucesso | Regras e erros |
|---|---|---|
| `GET /products` | 200 lista | só **ativos** do contexto; WAITER e OWNER |
| `GET /products/{id}` | 200 | inativo ou de outro estabelecimento → 404 |
| `POST /products` | 201 | OWNER, Op; 400 `VALIDATION_ERROR`; 404 estabelecimento |
| `POST /products/batch` | 201 lista | array de `ProductRequest`; vazio → 400; estabelecimentos diferentes → 400 |
| `PUT /products/{id}` | 200 | OWNER, Op; produto precisa estar ativo e no `establishment` do corpo, senão 404 |
| `DELETE /products/{id}` | 204 | OWNER, Op, Ctx; já inativo → 404; o produto fica inativo (itens já lançados mantêm o preço) |

### 5.8 Mesas

`TableResponse`:

```json
{ "id": "…", "number": 3, "status": "CLOSED", "createdAt": "…", "establishmentId": "…",
  "cardId": "…", "active": true, "occupied": true, "openOrderId": "…" }
```

- `occupied`: há comanda `OPEN` na mesa; `openOrderId`: id dela ou `null`; `cardId`: cartão dessa comanda ou `null`.
- `status`: legado (`OPEN` = livre, `CLOSED` = ocupada). Prefira `occupied`.
- A listagem traz também mesas **inativas** (`active: false`): filtre no Mobile.

| Rota | Corpo | Sucesso | Regras e erros |
|---|---|---|---|
| `GET /tables/establishment/{establishmentId}` | — | 200 lista | vínculo exigido (403 sem vínculo) |
| `GET /tables/{id}` | — | 200 | 404 inexistente; 403 sem vínculo |
| `GET /tables/card/{cardId}` | — | 200 | `cardId` é o **UUID** do cartão (não o código NFC); 404 se o cartão não tem comanda aberta |
| `POST /tables` | `{ "number": 3, "establishment": "uuid" }` (`number` ≥ 1, obrigatórios) | 201 | OWNER, estabelecimento ativo, Op. Número já usado por mesa ativa → 409; por mesa inativa → **reativa** a mesa existente |
| `PUT /tables/{id}` | `{ "number": 4 }` (≥ 1) | 200 | OWNER, Op. Número de outra mesa do estabelecimento (ativa ou inativa) → 409 |
| `DELETE /tables/{id}` | — | 204 | OWNER, Op; com comanda aberta → 409 `TABLE_OCCUPIED` |
| `PATCH /tables/{id}/card` | — | 410 `TABLE_CARD_LINK_REMOVED` | removida: o cartão é ligado à comanda |

### 5.9 Cartões NFC (somente OWNER)

`CardResponse`: `{ "id", "cardCode", "active", "createdAt", "establishmentId" }`.

| Rota | Corpo | Sucesso | Regras e erros |
|---|---|---|---|
| `GET /card` | — | 200 lista | Ctx; inclui cartões inativos; WAITER → 403 |
| `POST /card` | `{ "cardId": "04A1B2C3", "active": true, "estabilishment": "uuid" }` | 201 | `cardId` = código lido do NFC; `estabilishment` (grafia legada, com "i") obrigatório; `active` ignorado. OWNER, Op. Código já ativo no estabelecimento → 409; inativo → reativa. O `cardCode` é único **por estabelecimento** (V11): o mesmo cartão físico pode ser cadastrado em estabelecimentos diferentes. Estabelecimento inexistente → 404 |
| `DELETE /card/{cardId}` | — | 204 | `cardId` = UUID. Ctx, OWNER, Op. Em comanda aberta → 409 `CARD_IN_USE`; já inativo → 409 |

### 5.10 Comandas e itens (OWNER e WAITER, Ctx)

Visão da comanda (`GetOrderByCardIdResponse`, usada por `GET /order/by-card` e `POST /order/items`):

```json
{
  "orderId": "00000000-0000-4000-8000-000000000101",
  "status": "OPEN",
  "tableNumber": 3,
  "items": [
    { "id": "…", "quantity": 2, "price": 12.50,
      "product": { "id": "…", "name": "Cerveja", "unitPrice": 12.50 } }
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

- `orderId` e `status` são strings; `items[].price` é o preço **congelado** no item; `items[].product.unitPrice` é o preço atual do produto, só informativo.
- Totais calculados pelo servidor com a mesma regra do resumo financeiro.

| Rota | Corpo | Sucesso | Regras e erros |
|---|---|---|---|
| `GET /order/by-card/{cardCode}` | — | 200 visão | `cardCode` = código NFC. Cartão inexistente no contexto → 404 `"Card not found"`; sem comanda aberta → 404 `"Card not linked to any table."` (cartão livre). Funciona com cartão inativo |
| `POST /order/by-card/{cardCode}` | `{ "table": "uuid" }` | 201 `{ "id", "status", "tableNumber" }` | abre comanda **vazia**. Op. Cartão em comanda aberta → 409 `CARD_IN_USE`; mesa ocupada → 409 `TABLE_OCCUPIED`; inativos → 409 `CARD_INACTIVE` / `TABLE_INACTIVE`; 404 cartão/mesa |
| `POST /order/items` | ver abaixo | 200 visão | Op. Abre a comanda se cartão e mesa estiverem livres; se o cartão já tem comanda **nesta** mesa, inclui nela; em outra mesa → 409 `CARD_IN_USE`; mesa com outra comanda → 409 `TABLE_OCCUPIED`; produto inativo → 409 `PRODUCT_INACTIVE`; produto inexistente → 404; 400 sem itens, sem `cardCode`/`tableId`, `productId` nulo ou `quantity` ≤ 0. O mesmo produto soma à quantidade do item existente |
| `DELETE /order/items/{itemId}?reason=texto` | — | 204 | `reason` opcional (auditoria `ITEM_REMOVED`). Só em comanda aberta (409 `CONFLICT`). Não pode deixar o total abaixo do pago + reservado → 409 `PAYMENTS_EXCEED_TOTAL`. Item de outro estabelecimento → 404 |
| `POST /order/close/{orderId}` | — | 204 | saldo zero e sem reservas, senão 409 `BALANCE_DUE`; já fechada → 409 `CONFLICT`; 404 |

Body de `POST /order/items` (`AddItemsRequest`):

```json
{ "cardCode": "04A1B2C3", "tableId": "00000000-0000-4000-8000-0000000000c3",
  "items": [ { "productId": "00000000-0000-4000-8000-0000000000d4", "quantity": 2 } ] }
```

`items[].price` existe no DTO (`PedidoDTO`) mas é **ignorado**.

Não existe rota para alterar a quantidade de um item: remova o item e inclua de novo.

### 5.11 Financeiro e InfiniteTap

Contratos completos em [payments-api.md](payments-api.md). Resumo:

| Rota | Quem | Corpo | Sucesso |
|---|---|---|---|
| `GET /order/{id}/payments` | OWNER, WAITER | — | 200 `OrderFinancialSummaryResponse` (WAITER vê só pagamentos em dinheiro) |
| `POST /order/{id}/payments/cash` | OWNER, WAITER | `{ "amount"?, "receivedAmount", "clientRequestId"? }` | 201 (200 se repetição) resumo |
| `PUT /order/{id}/service-fee-waiver` | OWNER | `{ "waived": true }` | 200 resumo |
| `POST /order/{id}/payments/infinitepay-tap/start` | OWNER | `{ "paymentMethod": "CREDIT"\|"DEBIT", "installments"?, "amount"?, "clientRequestId"? }` | 201 (200 repetição) `TapStartResponse` |
| `POST /order/{id}/payments/{pid}/device-report` | OWNER | parâmetros da `result_url` | 200 resumo |
| `POST /order/{id}/payments/{pid}/confirm` | OWNER | — | 200 resumo (só `DEVICE_REPORTED`) |
| `POST /order/{id}/payments/{pid}/reject` | OWNER | `{ "reason"? }` (máx. 255) | 200 resumo |
| `POST /order/{id}/payments/{pid}/cancel` | OWNER | `{ "reason"? }` | 200 resumo (só `PENDING`) |
| `GET /order/{id}/payments/{pid}` | OWNER | — | 200 `OrderPaymentResponse` |

Regras: só `CONFIRMED` quita; `PENDING`/`DEVICE_REPORTED` reservam; o retorno do dispositivo nunca confirma; só o OWNER concilia; fechar exige saldo zero e nenhuma reserva.

### 5.12 Dashboard — `GET /dashboard/establishment/{establishmentId}?period=7d`

- OWNER do estabelecimento, que precisa estar ativo (403 caso contrário). `period`: `today`, `7d` (padrão) ou `30d`; outro valor → 400.
- `revenue`: soma do `totalAmount` congelado das comandas fechadas no período, pela data de **fechamento** (inclui a taxa cobrada e respeita a dispensa). Não é dinheiro recebido; comandas abertas não entram.
- `completedOrders`, `averageTicket` (= revenue / completedOrders, 2 casas), `salesByDay[]` (`date` `YYYY-MM-DD`, um dia por entrada do período, com 0 nos dias sem venda), `topProducts[]` (até 5, por quantidade; `revenue` = itens pelo preço congelado, sem a taxa).
- As datas usam o fuso do servidor. PRECISA VALIDAR o fuso do servidor em produção.

---

## 6. Matriz de permissões

| Funcionalidade | OWNER | WAITER | Sem autenticação |
|---|---|---|---|
| Cadastro, login, recuperação de senha | sim | sim | sim |
| `/me` | sim | sim | não (401) |
| Criar estabelecimento | com assinatura pendente | com assinatura pendente | não |
| Alterar/desativar estabelecimento | sim | não (403) | não |
| Listar estabelecimentos (`GET /establishments`) | sim | sim | não |
| Pedir entrada / ver e cancelar as próprias solicitações | sim | sim | não |
| Ver e decidir solicitações do estabelecimento | sim | não (403) | não |
| Consultar nomes de usuários (`/users/by-ids`) | sim | não (403) | não |
| Checkout e portal Stripe | sim (OWNER do estabelecimento) | só checkout sem estabelecimento (assinatura pendente) | não |
| Sincronizar assinatura | sim | não (403) | não |
| Configuração InfinitePay | sim | não (403) | não |
| Listar/consultar produtos | sim | sim | não |
| Criar/alterar/desativar produtos | sim | não (403) | não |
| Listar/consultar mesas | sim | sim | não |
| Criar/alterar/desativar mesas | sim | não (403) | não |
| Listar/cadastrar/desativar cartões | sim | não (403) | não |
| Consultar comanda, abrir, incluir e remover itens | sim | sim | não |
| Fechar comanda | sim | sim | não |
| Resumo financeiro | completo | só totais e pagamentos em dinheiro | não |
| Pagamento em dinheiro | sim | sim | não |
| Dispensar/restaurar taxa | sim | não (403) | não |
| InfiniteTap (todas as etapas e detalhe) | sim | não (403) | não |
| Dashboard | sim | não (403) | não |

Usuário sem nenhum vínculo: só cadastro/login, `/me`, listar estabelecimentos, solicitações próprias, checkout (assinatura pendente) e criar estabelecimento (com assinatura pendente).

---

## 7. Enums

| Enum | Valores | Onde aparece |
|---|---|---|
| `UserRoleEnum` | `USER`, `WAITER`, `OWNER` | `/me` e vínculos (`WAITER`/`OWNER`); `user.role` do login é o papel global (`USER`) |
| `JoinRequestStatus` | `PENDING`, `ACCEPTED`, `REJECTED` | solicitações |
| `OrderStatus` (string) | `OPEN`, `CLOSED`, `CANCELED` (`CANCELED` existe no enum mas não é produzido por nenhuma rota) | comanda |
| `TableStatusEnum` | `OPEN` (livre), `CLOSED` (ocupada) | mesa (legado) |
| `SubscriptionAccess` | `OPERATIONAL`, `GRACE`, `RESTRICTED` | `/me`, sync |
| `stripeStatus` (string) | status da Stripe (`active`, `trialing`, `past_due`, `canceled`, `unpaid`, `incomplete`…) ou `none`/`unverified` | `/me`, sync |
| `PaymentStatusEnum` | `PENDING`, `DEVICE_REPORTED`, `CONFIRMED`, `REJECTED`, `CANCELED` | pagamentos |
| `PaymentMethodEnum` | `CASH`, `INFINITEPAY_TAP` | pagamentos |
| `PaymentProviderEnum` | `MANUAL`, `INFINITEPAY` | pagamentos |
| `TapPaymentMethodEnum` | `CREDIT`, `DEBIT` (na resposta do start: `credit`/`debit`, para o deep link) | InfiniteTap |
| `TapDeviceIncidentKindEnum` | `LATE`, `DIVERGENT` | `deviceIncidents` |

---

## 8. Interfaces TypeScript

Os tipos refletem o JSON real. `Money` é número em reais; datas são strings.

```ts
type UUID = string;
type Money = number;            // reais, 2 casas (BigDecimal)
type LocalDateTime = string;    // ISO-8601 sem fuso
type InstantUTC = string;       // ISO-8601 com Z

interface ApiError {
  status: number; code: string; message: string; path: string; timestamp: InstantUTC;
  fields: { field: string; message: string }[];
}

// ---- Auth
interface RegisterRequest { name: string; email: string; password: string; role?: string }
interface RegisterResponse { id: UUID; name: string; email: string; role: 'USER' | 'WAITER' | 'OWNER'; active: boolean; createdAt: LocalDateTime }
interface LoginRequest { email: string; password: string }
interface LoginResponse {
  token: string;
  user: { id: UUID; name: string; email: string; role: 'USER' | 'WAITER' | 'OWNER';
          stripeCustomerId: string | null; subscriptionId: string | null;
          subscriptionActive: boolean; subscriptionDate: LocalDateTime | null };
}
interface ForgotPasswordRequest { email: string }
interface ResetPasswordRequest { token: string; newPassword: string }

// ---- /me
type SubscriptionAccess = 'OPERATIONAL' | 'GRACE' | 'RESTRICTED';
interface Subscription { access: SubscriptionAccess; stripeStatus: string; graceEndsAt: InstantUTC | null; currentPeriodEnd: InstantUTC | null }
interface Membership { establishmentId: UUID; establishmentName: string; establishmentActive: boolean | null; role: 'OWNER' | 'WAITER'; subscription: Subscription }
interface MeResponse { id: UUID; name: string; email: string; establishments: Membership[]; pendingSubscription: Subscription | null }

// ---- Estabelecimentos
interface CreateEstablishmentRequest { name: string; defaultServiceFeePercentage?: number } // 0 a 100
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

// ---- Stripe
interface CheckoutRequest { plan: string; priceId?: string; establishmentId?: UUID }
interface UrlResponse { url: string }

// ---- InfinitePay
interface InfinitePayConfigRequest { handle: string; docNumber: string }
interface InfinitePayConfigResponse { id: UUID; establishmentId: UUID; handle: string; docNumberMasked: string; active: boolean; updatedByName: string | null; createdAt: InstantUTC; updatedAt: InstantUTC }

// ---- Produtos, mesas, cartões
interface ProductRequest { name: string; price: Money; establishment: UUID; description?: string; category?: string }
interface ProductResponse { id: UUID; name: string; description: string | null; category: string | null; price: Money; active: boolean; createdAt: LocalDateTime; establishmentId: UUID }
interface CreateTableRequest { number: number; establishment: UUID }
interface UpdateTableRequest { number: number }
interface TableResponse { id: UUID; number: number; status: 'OPEN' | 'CLOSED'; createdAt: LocalDateTime; establishmentId: UUID; cardId: UUID | null; active: boolean; occupied: boolean; openOrderId: UUID | null }
interface CreateCardRequest { cardId: string; active?: boolean; estabilishment: UUID }
interface CardResponse { id: UUID; cardCode: string; active: boolean; createdAt: LocalDateTime; establishmentId: UUID }

// ---- Comanda
interface CreateOrderRequest { table: UUID }
interface CreateOrderResponse { id: UUID; status: string; tableNumber: number }
interface AddItemsRequest { cardCode: string; tableId: UUID; items: { productId: UUID; quantity: number; price?: Money }[] }
interface OrderItem { id: UUID; quantity: number; price: Money; product: { id: UUID; name: string; unitPrice: Money } }
interface OrderView {
  orderId: string; status: 'OPEN' | 'CLOSED' | 'CANCELED'; tableNumber: number; items: OrderItem[];
  subtotalAmount: Money; serviceFeePercentage: number; serviceFeeAmount: Money; totalAmount: Money;
  serviceFeeWaived: boolean; createdAt: LocalDateTime; closedAt: LocalDateTime | null;
}

// ---- Financeiro
type PaymentStatus = 'PENDING' | 'DEVICE_REPORTED' | 'CONFIRMED' | 'REJECTED' | 'CANCELED';
interface CashPaymentRequest { amount?: Money; receivedAmount: Money; clientRequestId?: UUID }
interface TapStartRequest { paymentMethod: 'CREDIT' | 'DEBIT'; installments?: number; amount?: Money; clientRequestId?: UUID }
interface TapDeviceReportRequest { orderId: string; transactionNsu?: string; authorizationCode?: string; cardBrand?: string; userId?: string; accessId?: string; handle?: string; merchantDocument?: string; warning?: string }
interface ReasonRequest { reason?: string }
interface ServiceFeeWaiverRequest { waived: boolean }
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
}
interface OrderFinancialSummary {
  orderId: UUID; status: 'OPEN' | 'CLOSED' | 'CANCELED'; subtotal: Money; serviceFeePercentage: number;
  serviceFeeWaived: boolean; serviceFeeAmount: Money; total: Money; paidAmount: Money; pendingAmount: Money;
  balanceDue: Money; availableToPay: Money; canClose: boolean; legacyUntracked: boolean; payments: OrderPayment[];
}
interface TapStartResponse {
  paymentId: UUID; orderId: UUID; status: PaymentStatus; amount: Money; amountInCents: number; reference: string;
  paymentMethod: 'credit' | 'debit'; installments: number | null; handle: string; docNumber: string;
  created: boolean; summary: OrderFinancialSummary;
}

// ---- Dashboard
interface DashboardResponse {
  revenue: Money; completedOrders: number; averageTicket: Money;
  salesByDay: { date: string; revenue: Money }[];
  topProducts: { productId: UUID; name: string; quantity: number; revenue: Money }[];
}
```

Calculados exclusivamente pelo Backend (nunca enviar): todos os totais (`subtotal*`, `serviceFee*`, `total*`, `paidAmount`, `pendingAmount`, `balanceDue`, `availableToPay`, `canClose`), `items[].price`, `changeAmount`, `amountInCents`, `reference`, `status` de pagamento, `occupied`, `openOrderId`, `access`, papéis e vínculos.

---

## 9. Exemplos de erro

```json
// 400 validação (POST /products sem preço)
{ "status": 400, "code": "VALIDATION_ERROR", "message": "…", "path": "/products", "timestamp": "…Z",
  "fields": [ { "field": "price", "message": "<texto do Bean Validation>" } ] }

// 401 token expirado
{ "status": 401, "code": "TOKEN_EXPIRED", "message": "…", "path": "/me", "timestamp": "…Z", "fields": [] }

// 403 WAITER tentando InfiniteTap
{ "status": 403, "code": "PERMISSION_DENIED", "message": "Somente o proprietário pode executar esta operação", "path": "/order/…/payments/infinitepay-tap/start", "timestamp": "…Z", "fields": [] }

// 400 contexto ausente (usuário com 2 vínculos, GET /products sem header)
{ "status": 400, "code": "ESTABLISHMENT_CONTEXT_REQUIRED", "message": "Informe o estabelecimento no header X-Establishment-Id", "path": "/products", "timestamp": "…Z", "fields": [] }

// 403 header de estabelecimento sem vínculo
{ "status": 403, "code": "MEMBERSHIP_REQUIRED", "message": "Você não possui acesso a este estabelecimento", "path": "/products", "timestamp": "…Z", "fields": [] }

// 403 assinatura restrita ao incluir itens
{ "status": 403, "code": "SUBSCRIPTION_INACTIVE", "message": "Assinatura do estabelecimento inativa. …", "path": "/order/items", "timestamp": "…Z", "fields": [] }

// 409 fechar com saldo
{ "status": 409, "code": "BALANCE_DUE", "message": "A comanda ainda tem saldo a pagar (R$ 17,50).", "path": "/order/close/…", "timestamp": "…Z", "fields": [] }

// 409 mesa ocupada (mensagem legada em inglês)
{ "status": 409, "code": "TABLE_OCCUPIED", "message": "Table is already linked to another card.", "path": "/order/items", "timestamp": "…Z", "fields": [] }
```

---

## 10. Fluxos operacionais

### A — Novo usuário
1. `POST /auth/register` → 201.
2. `POST /auth/login` → guardar `token` (AsyncStorage) e configurar o `Authorization` no Axios.
3. Ao abrir o app: com token salvo, chamar `GET /me`. 200 = sessão válida; 401 = limpar o token e ir ao login.
4. A partir do `/me`: sem vínculos → telas de "criar estabelecimento" ou "pedir entrada"; um vínculo → usá-lo como ativo; vários → tela de escolha (guardar `establishmentId`).

### B — Criar estabelecimento (OWNER)
1. `POST /stripe/checkout` `{ "plan": "<código>" }` sem `establishmentId` → abrir a `url`.
2. Retorno `cardorder://success`: aguardar o webhook e consultar `GET /me` até `pendingSubscription.access` ser `OPERATIONAL` (PRECISA VALIDAR o tempo do webhook).
3. `POST /establishments` `{ "name", "defaultServiceFeePercentage"? }` → 201 (403 `SUBSCRIPTION_REQUIRED` se a assinatura pendente ainda não estiver operacional).
4. `GET /me`: o novo vínculo aparece como `OWNER`, com a assinatura associada.
5. Para um **segundo** estabelecimento: criar exige uma nova assinatura pendente (checkout sem `establishmentId`, que falha com 400 se o usuário já for OWNER de vários; com um único, o checkout vai para ele). PRECISA VALIDAR esse caso de negócio.

### C — Entrada de funcionário
1. Usuário: `GET /establishments` (busca) → `POST /establishment-join-requests` `{ "establishmentId" }`.
2. Usuário acompanha: `GET /establishment-join-requests/me`.
3. OWNER: `GET /establishment-join-requests/establishment/{id}/pending` + `POST /users/by-ids` (nomes).
4. OWNER: `PATCH /establishment-join-requests/{requestId}/status` `{ "status": "ACCEPTED" }` (ou `REJECTED`). O aceite cria o vínculo WAITER.
5. Funcionário: `GET /me` → novo vínculo `WAITER`.
6. Opcional (legado): `POST /establishments/{id}` `{ "userId", "role": "WAITER" }` só confirma.

### D — Cadastro operacional (OWNER, assinatura operacional)
1. `POST /products` (ou `/products/batch`) com `establishment`.
2. `POST /tables` `{ "number", "establishment" }`.
3. Ler o NFC → `POST /card` `{ "cardId": "<código lido>", "estabilishment" }`.
4. Conferir: `GET /products`, `GET /tables/establishment/{id}`, `GET /card` (com o header).

### E — Venda completa (dinheiro)
1. Mesa: `GET /tables/establishment/{id}` → escolher uma com `occupied: false` (ou a do cartão).
2. Ler o cartão NFC → `GET /order/by-card/{cardCode}`:
   - 200: comanda aberta (usar `tableNumber` e `orderId`);
   - 404 "Card not linked to any table.": cartão livre, abrir comanda na mesa escolhida.
3. Incluir itens: `POST /order/items` `{ cardCode, tableId, items }` → 200 com a visão atualizada (abre a comanda se preciso).
4. Ajustes: `DELETE /order/items/{itemId}?reason=...`; OWNER pode `PUT /order/{orderId}/service-fee-waiver`.
5. Cobrar: `GET /order/{orderId}/payments` → mostrar `total`, `paidAmount`, `availableToPay`.
6. Dinheiro: `POST /order/{orderId}/payments/cash` `{ "amount"?, "receivedAmount", "clientRequestId" }` (gerar um `clientRequestId` por toque no botão, para repetir com segurança). Resposta traz `changeAmount` do pagamento e o saldo.
7. Repetir até `canClose: true` (pagamentos parciais e mistos são permitidos).
8. `POST /order/close/{orderId}` → 204. A mesa e o cartão ficam livres.

### F — Venda com InfinitePay Tap (somente OWNER)
1. Pré-requisito: configuração InfinitePay ativa (`GET /establishments/{id}/infinitepay-config`).
2. `POST /order/{orderId}/payments/infinitepay-tap/start` `{ "paymentMethod": "DEBIT", "clientRequestId" }` (ou `CREDIT` com `installments` 1–12; `amount` opcional, padrão = disponível) → `PENDING`, reserva o valor.
3. Montar o deep link (`infinitepaydash://infinitetap-app?amount={amountInCents}&payment_method={paymentMethod}&installments=…&order_id={reference}&result_url=…&app_client_referrer=…&handle={handle}&doc_number={docNumber}`) e abrir o app InfinitePay.
4. Na `result_url` (sucesso **ou** erro): `POST …/payments/{paymentId}/device-report` com todos os parâmetros recebidos (`orderId` = `order_id`) → `DEVICE_REPORTED`. Não confirma nada.
5. OWNER confere o NSU no extrato InfinitePay e chama `confirm` (quita) ou `reject` (libera). Desistência antes do retorno: `cancel` (só `PENDING`).
6. Retornos tardios ou divergentes respondem 409 (`TAP_DEVICE_REPORT_LATE`/`_DIVERGENT`), ficam registrados em `deviceIncidents` e não alteram nada.
7. Saldo zero → `POST /order/close/{orderId}`.

### G — Trocar de estabelecimento
1. `GET /me` → escolher outro `establishmentId`.
2. Atualizar o valor salvo e o header `X-Establishment-Id` do Axios; recarregar produtos, mesas, cartões e comandas.

### H — Assinatura em atraso
1. `/me` com `access: "GRACE"`: avisar e oferecer `POST /stripe/portal`.
2. `access: "RESTRICTED"`: o app deve esconder abrir comanda/incluir itens e cadastros (o servidor responde 403 `SUBSCRIPTION_INACTIVE`); consultas, pagamentos e fechamento continuam. Após regularizar: `POST /establishments/{id}/subscription/sync` ou `GET /me`.

---

## 11. Pontos de atenção, lacunas e PRECISA VALIDAR

1. **Corrigido:** `GET /establishments/{id}` exige vínculo e responde 404 para id inexistente; a consulta de papel WAITER aceita só o próprio usuário ou o OWNER. `GET /establishments` continua aberto a qualquer usuário autenticado, mas só com os estabelecimentos **ativos**, porque é a busca do fluxo de entrada. Restringir mais (por exemplo, código de convite) é decisão pendente.
2. **Corrigido:** `PUT /establishments/{id}` com `active` ausente mantém o valor atual.
3. **Corrigido:** `POST /establishments` valida nome e taxa (0 a 100), responde 201 e, sem assinatura, 403 `SUBSCRIPTION_REQUIRED` com corpo.
4. **Taxa de serviço**: só na criação (agora validada de 0 a 100), sem rota de alteração e sem exposição nas respostas do estabelecimento (decisão pendente).
5. ~~`cardCode` único no sistema inteiro~~ — **Corrigido** (V11): a unicidade agora é `(establishment_id, card_code)`.
6. **Cartões só para OWNER**: o WAITER não lista cartões (`GET /card` → 403).
7. **Listagens com inativos**: `GET /tables/establishment/{id}` e `GET /card` incluem itens inativos; `GET /products` não. Intencional: a tela de cartões do Mobile mostra os inativos e o PDV filtra as mesas ativas.
8. **Corrigido:** `POST /auth/forgot-password` responde 200 para qualquer e-mail.
9. **Corrigido:** falha da Stripe no cadastro → 502 `STRIPE_UNAVAILABLE`, sem gravar nada.
10. **Corrigido:** `POST /stripe/portal` sem cliente Stripe → 409 `STRIPE_CUSTOMER_MISSING`; falha da Stripe → 502.
11. **Mensagens legadas em inglês** em comanda/itens (`"Card not found"`, `"Table is already linked to another card."`…): use o `code`.
12. **Não existe**: listagem/histórico de comandas, gestão de funcionários (remover vínculo, trocar papel), alteração de taxa, perfil/senha do usuário logado, estorno, refresh token.
13. **PRECISA VALIDAR**: valor de `JWT_EXPIRATION` e `STRIPE_PLANS` por ambiente; fuso do servidor (datas `LocalDateTime` e dashboard); formato exato da fração de segundos; conteúdo do e-mail de redefinição; tempo do webhook da Stripe; homologação do InfiniteTap em dispositivo real (`order_id` UUID, retorno de erro).
14. **Mobile (não é do Backend):** o hook de entrada (`useJoinEstablishment`) chama `GET /establishment-join-requests/establishment/{id}` para cada estabelecimento; essa rota é só do OWNER e responde 403 para quem pede entrada. O Mobile deve usar `GET /establishment-join-requests/me`. O app também chama `/establishment-join-requests/establishment/{id}/user/{userId}/waiter`, que não existe; a rota real é `/establishments/establishment/{id}/user/{userId}/waiter`.
