# Contratos usados pelo Mobile (MVP)

Referência completa de todas as rotas: [api-reference.md](api-reference.md). Complementa [payments-api.md](payments-api.md), que cobre o resumo financeiro, pagamentos, InfiniteTap, dispensa de taxa e fechamento.

Regras gerais:
- Autenticação: `Authorization: Bearer <jwt>`. Com mais de um vínculo, envie `X-Establishment-Id`; sem ele, a API responde 400 `ESTABLISHMENT_CONTEXT_REQUIRED`.
- Valores monetários: números JSON com 2 casas, sempre calculados pelo servidor. Datas `LocalDateTime` sem fuso (`2026-11-28T14:34:31.783`); `Instant` em UTC com `Z`.
- Erros: `{ status, code, message, path, timestamp, fields }`.

## Cartões NFC

`GET /card` e `POST /card` (201), ambos somente OWNER (WAITER: 403):

```http
POST /card
{ "cardId": "04A1B2C3", "active": true, "estabilishment": "5a54…" }
```

```json
{
  "id": "da1c…", "cardCode": "04A1B2C3", "active": true,
  "createdAt": "2026-11-28T14:31:00.123", "establishmentId": "5a54…"
}
```

`GET /card` devolve a lista nesse formato. Não há objeto `establishment` aninhado.

## Visão da comanda

`GET /order/by-card/{cardCode}` e `POST /order/items` devolvem o mesmo formato:

```http
POST /order/items
{ "cardCode": "04A1B2C3", "tableId": "994a…", "items": [ { "productId": "85d3…", "quantity": 2 } ] }
```

```json
{
  "orderId": "8b87…", "status": "OPEN", "tableNumber": 3,
  "items": [
    { "id": "…", "quantity": 2, "price": 12.50,
      "product": { "id": "85d3…", "name": "Cerveja", "unitPrice": 12.50 } }
  ],
  "subtotalAmount": 25.00, "serviceFeePercentage": 10.00, "serviceFeeAmount": 2.50,
  "totalAmount": 27.50, "serviceFeeWaived": false,
  "createdAt": "2026-11-28T14:31:00.123", "closedAt": null
}
```

- `items[].price`: preço congelado quando o item foi incluído. `items[].product.unitPrice` é o preço atual do produto, só informativo. O `price` enviado pelo cliente é ignorado.
- Totais pela mesma regra do resumo financeiro: percentual congelado no primeiro pagamento, dispensa da taxa e, na comanda fechada, os valores do fechamento.
- `POST /order/items` abre a comanda se o cartão e a mesa estiverem livres. Erros: 409 `TABLE_OCCUPIED` / `CARD_IN_USE` / `PRODUCT_INACTIVE`, 403 `SUBSCRIPTION_INACTIVE` (assinatura RESTRICTED), 404 produto, mesa ou cartão inexistente ou de outro estabelecimento, 400 sem itens ou quantidade inválida.

## Mesas

`GET /tables/establishment/{establishmentId}` (vínculo exigido; outro estabelecimento responde 403), `GET /tables/{id}` e `GET /tables/card/{cardId}`:

```json
{
  "id": "994a…", "number": 3, "status": "CLOSED", "createdAt": "…",
  "establishmentId": "5a54…", "cardId": "da1c…", "active": true,
  "occupied": true, "openOrderId": "8b87…"
}
```

- `occupied`: existe comanda `OPEN` na mesa. `openOrderId`: o id dela, ou `null`. Comanda fechada não ocupa.
- `cardId`: cartão da comanda aberta, ou `null`. Não existe vínculo fixo entre cartão e mesa.
- `status` é legado: `OPEN` = livre, `CLOSED` = ocupada. Prefira `occupied`.

## Usuário autenticado

`GET /me`:

```json
{
  "id": "ce36…", "name": "Ana", "email": "ana@exemplo.com",
  "establishments": [
    { "establishmentId": "5a54…", "establishmentName": "The Coffee", "establishmentActive": true,
      "role": "OWNER",
      "subscription": { "access": "OPERATIONAL", "stripeStatus": "active",
                        "graceEndsAt": null, "currentPeriodEnd": "2026-12-10T12:00:00Z" } },
    { "establishmentId": "7b21…", "establishmentName": "Bar B", "establishmentActive": true,
      "role": "WAITER",
      "subscription": { "access": "GRACE", "stripeStatus": "past_due",
                        "graceEndsAt": "2026-12-03T12:00:00Z", "currentPeriodEnd": "…" } }
  ],
  "pendingSubscription": null
}
```

- Um item por vínculo, com o papel e a assinatura **daquele** estabelecimento.
- `access`: `OPERATIONAL`, `GRACE` (past_due dentro dos 7 dias de carência, até `graceEndsAt`) ou `RESTRICTED`. Sem assinatura: `stripeStatus` `"none"`; migrada e ainda não sincronizada: `"unverified"`. As duas ficam `RESTRICTED`.
- `pendingSubscription`: assinatura paga antes do primeiro estabelecimento, ainda não associada; `null` se não houver.
- Os campos globais legados do usuário (`subscriptionActive`) não aparecem e não autorizam nada.

## Solicitações de entrada

`GET /establishment-join-requests/me`: solicitações do próprio usuário do token.

```json
[ { "id": "…", "establishmentId": "5a54…", "userId": "ce36…", "status": "PENDING" } ]
```

`status`: `PENDING`, `ACCEPTED`, `REJECTED`. Criar: `POST /establishment-join-requests` `{ "establishmentId" }`. Cancelar a própria pendente: `DELETE /establishment-join-requests/{id}`. O OWNER usa `GET /establishment-join-requests/establishment/{id}` (e `/pending`) e decide com `PATCH /establishment-join-requests/{id}/status`; o aceite cria o vínculo WAITER no servidor.

## Dashboard (OWNER)

`GET /dashboard/establishment/{establishmentId}?period=today|7d|30d`:

```json
{
  "revenue": 67.50, "completedOrders": 3, "averageTicket": 22.50,
  "salesByDay": [ { "date": "2026-11-27", "revenue": 27.50 }, { "date": "2026-11-28", "revenue": 40.00 } ],
  "topProducts": [ { "productId": "…", "name": "Cerveja", "quantity": 5, "revenue": 62.50 } ]
}
```

- `revenue`: vendas finalizadas, soma do `totalAmount` congelado das comandas fechadas no período, pela **data de fechamento** (inclui a taxa efetivamente cobrada e respeita a dispensa).
- Não é dinheiro recebido: comandas abertas, inclusive com pagamentos `PENDING` ou `DEVICE_REPORTED`, não entram.
- `topProducts[].revenue`: valor dos itens pelo preço congelado, sem a taxa.
- `period` inválido: 400. WAITER ou outro estabelecimento: 403.

## Taxa de serviço do estabelecimento

- Definida só na criação: `POST /establishments` com `defaultServiceFeePercentage` (opcional; ausente = 0). Não há validação de faixa nesse campo hoje.
- `PUT /establishments/{id}` **não** altera a taxa; não existe rota para o OWNER mudá-la depois. A resposta dos estabelecimentos também não expõe o percentual.
- Por comanda: o percentual vigente é congelado no primeiro pagamento; o OWNER pode dispensar ou restaurar a taxa (`PUT /order/{id}/service-fee-waiver`, ver payments-api.md).
