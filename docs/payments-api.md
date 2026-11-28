# Pagamentos de comanda e InfiniteTap — contrato da API

Contrato implementado no Backend do CardOrder (branch `feat/establishment-infinitepay-config`).
O Swagger (`/swagger-ui/index.html`) traz as mesmas rotas com resumo e códigos de erro.

Princípios:

- O Backend calcula total, taxa, saldo, troco e reservas. Valores enviados pelo cliente nunca são o valor devido.
- **Somente `CONFIRMED` quita o saldo.** O retorno do app InfinitePay nunca confirma um pagamento.
- Todas as rotas exigem JWT. O estabelecimento vem do vínculo real do usuário (`X-Establishment-Id` quando ele tem mais de um vínculo).
- Corpo de erro padrão: `{ "status", "code", "message", "path", "timestamp", "fields" }`.

## Permissões

| Operação | OWNER | WAITER |
|---|---|---|
| Configuração InfinitePay (consultar, criar/atualizar, desativar) | sim | não (403) |
| Resumo financeiro `GET /order/{id}/payments` | completo | só totais e pagamentos em dinheiro |
| Pagamento em dinheiro | sim | sim |
| Todas as etapas do InfiniteTap (iniciar, retorno, confirmar, recusar, cancelar, detalhe) | sim | não (403) |
| Rota antiga `POST …/payments/infinitepay-tap` | 410 | 410 |
| Dispensar/restaurar taxa de serviço | sim | não (403) |
| Remover item de comanda aberta | sim | sim |

O WAITER nunca recebe lançamentos InfiniteTap, NSU, autorização, modalidade, parcelas, conta enviada ou dados de conciliação, inclusive em respostas repetidas.

## Configuração InfinitePay do estabelecimento

Base: `/establishments/{establishmentId}/infinitepay-config` (somente OWNER do estabelecimento).

| Método | Resposta | Erros |
|---|---|---|
| `GET` | 200 configuração ativa, documento mascarado | 404 `INFINITEPAY_NOT_CONFIGURED`, 403 |
| `PUT` | 200 criada ou atualizada | 400 `VALIDATION_ERROR` / `INFINITEPAY_INVALID_DOC_NUMBER`, 409 `INFINITEPAY_CONFIG_CONFLICT`, 403 |
| `DELETE` | 204 desativada (a linha é mantida para o histórico) | 404 `INFINITEPAY_NOT_CONFIGURED`, 403 |

```http
PUT /establishments/5a54.../infinitepay-config
{ "handle": "meu_bar", "docNumber": "27.346.981/0001-44" }
```

```json
{
  "id": "…", "establishmentId": "5a54…", "handle": "meu_bar",
  "docNumberMasked": "**********0144", "active": true,
  "updatedByName": "Lucas", "createdAt": "…", "updatedAt": "…"
}
```

- `handle`: letras, dígitos, `_`, `.` e `-` (até 100).
- `docNumber`: CPF (11) ou CNPJ (14 dígitos); a pontuação é removida. Guardado criptografado (AES-256-GCM, chave fora do banco) e nunca registrado em log.
- Sem a chave de criptografia configurada no servidor, as operações que leem ou gravam documento respondem 503 `DOCUMENT_ENCRYPTION_UNAVAILABLE` (configuração, início do Tap e retorno com `merchantDocument`). Leituras de resumo e detalhe seguem funcionando, com os campos de documento nulos.
- No máximo uma configuração ativa por estabelecimento.

## Saldo e reservas

`GET /order/{orderId}/payments` devolve:

```json
{
  "orderId": "…", "status": "OPEN",
  "subtotal": 25.00, "serviceFeePercentage": 10.00, "serviceFeeWaived": false,
  "serviceFeeAmount": 2.50, "total": 27.50,
  "paidAmount": 10.00, "pendingAmount": 17.50,
  "balanceDue": 17.50, "availableToPay": 0.00,
  "canClose": false, "legacyUntracked": false,
  "payments": [ … ]
}
```

- `paidAmount`: soma dos `CONFIRMED`.
- `pendingAmount`: soma dos `PENDING` e `DEVICE_REPORTED`. Esse valor fica reservado e impede cobrança duplicada.
- `balanceDue = total − paidAmount`; `availableToPay = total − paidAmount − pendingAmount` (limite de um novo pagamento).
- `canClose`: comanda aberta, sem reservas e com saldo zero. `POST /order/close/{id}` responde 409 `BALANCE_DUE` caso contrário.
- `legacyUntracked: true`: comanda fechada antes do módulo de pagamentos; `balanceDue` 0 e lista vazia.
- O percentual da taxa fica congelado no primeiro pagamento.

## Dinheiro

```http
POST /order/{orderId}/payments/cash
{ "amount": 10.00, "receivedAmount": 20.00, "clientRequestId": "uuid opcional" }
```

- `amount` ausente = todo o saldo disponível. O troco é `receivedAmount − amount`.
- 201 novo; 200 repetição do mesmo `clientRequestId` (mesma visão do papel).
- Erros: 400 `CASH_RECEIVED_INSUFFICIENT`, `VALIDATION_ERROR`; 409 `PAYMENT_EXCEEDS_BALANCE`, `NOTHING_TO_PAY`, `ORDER_NOT_OPEN`, `IDEMPOTENCY_KEY_REUSED`.

## InfiniteTap

Fluxo único: início → retorno do dispositivo → conciliação. Não há outro caminho até `DEVICE_REPORTED`.

| De | Para | Quem/rota |
|---|---|---|
| — | `PENDING` | OWNER, `start` |
| `PENDING` | `DEVICE_REPORTED` | OWNER, `device-report` |
| `PENDING` | `CANCELED` | OWNER, `cancel` |
| `PENDING` ou `DEVICE_REPORTED` | `REJECTED` | OWNER, `reject` |
| `DEVICE_REPORTED` | `CONFIRMED` | OWNER, `confirm` |

`PENDING` e `DEVICE_REPORTED` reservam saldo; `REJECTED` e `CANCELED` liberam.

### 1. Iniciar (OWNER)

```http
POST /order/{orderId}/payments/infinitepay-tap/start
{ "amount": 27.50, "paymentMethod": "CREDIT", "installments": 3, "clientRequestId": "uuid opcional" }
```

| Regra | Erro |
|---|---|
| `paymentMethod` obrigatório (`CREDIT` ou `DEBIT`) | 400 `TAP_PAYMENT_METHOD_REQUIRED` |
| Crédito: `installments` de 1 a 12, cada parcela ≥ R$ 1,00 | 400 `TAP_INSTALLMENTS_INVALID` |
| Débito: sem `installments` | 400 `TAP_INSTALLMENTS_INVALID` |
| Valor mínimo R$ 1,00 | 400 `TAP_AMOUNT_BELOW_MINIMUM` |
| Conta InfinitePay ativa no estabelecimento | 409 `INFINITEPAY_NOT_CONFIGURED` |
| Criptografia de documentos configurada no servidor | 503 `DOCUMENT_ENCRYPTION_UNAVAILABLE` |
| Valor ≤ disponível | 409 `PAYMENT_EXCEEDS_BALANCE` / `NOTHING_TO_PAY` |

Nenhuma regra violada cria pagamento, reserva ou evento de auditoria.

Idempotência por `clientRequestId` (opcional): a mesma chave com a mesma modalidade, as mesmas parcelas e o mesmo valor devolve a tentativa original (200, `created: false`); sem `amount`, vale o valor já reservado. Com valor, modalidade ou parcelas diferentes: 409 `IDEMPOTENCY_KEY_REUSED`, sem nova tentativa. Sem `clientRequestId`, cada chamada cria uma tentativa.

`docNumber` vem completo (só dígitos) porque é o `doc_number` do Deep Link; é a única resposta com o documento completo. Resposta 201 (200 em repetição):

```json
{
  "paymentId": "8b1c…", "orderId": "…", "status": "PENDING",
  "amount": 27.50, "amountInCents": 2750, "reference": "8b1c…",
  "paymentMethod": "credit", "installments": 3,
  "handle": "meu_bar", "docNumber": "27346981000144",
  "created": true, "summary": { … }
}
```

### 2. Deep Link (montado pelo Mobile)

Conforme a [documentação oficial](https://www.infinitepay.io/checkout-tap):

```
infinitepaydash://infinitetap-app?amount={amountInCents}&payment_method={paymentMethod}
  &installments={installments, só no crédito}&order_id={reference}
  &result_url={deep link do app}&app_client_referrer={nome fixo do app}
  &handle={handle}&doc_number={docNumber}&af_force_deeplink=true (iOS)
```

`result_url`, `app_client_referrer` e `af_force_deeplink` pertencem ao app e não vêm do Backend.
`handle` e `docNumber` são a conta do estabelecimento no momento do início (snapshot), e o Mobile não escolhe outra.

### 3. Retorno do dispositivo (OWNER)

Repasse os parâmetros recebidos na `result_url`, tanto no sucesso quanto no erro:

```http
POST /order/{orderId}/payments/{paymentId}/device-report
{
  "orderId": "8b1c…", "transactionNsu": "uuid do InfinitePay", "authorizationCode": "A1B2",
  "cardBrand": "mastercard", "userId": "…", "accessId": "…",
  "handle": "meu_bar", "merchantDocument": "27.346.981/0001-44", "warning": null
}
```

- `orderId` deve ser exatamente a `reference`. Ausente ou divergente: 422 `TAP_ORDER_ID_MISMATCH`, auditado, e o pagamento continua `PENDING` com a reserva mantida.
- Resultado: `DEVICE_REPORTED`. **Não confirma**, com ou sem `warning`.
- Retorno idêntico repetido (mesmo `orderId` e NSU) em `DEVICE_REPORTED` ou `CONFIRMED`: 200, sem novo registro.
- **Divergente** (NSU diferente do registrado, em `DEVICE_REPORTED` ou `CONFIRMED`): 409 `TAP_DEVICE_REPORT_DIVERGENT`.
- **Tardio** (depois de `CANCELED` ou `REJECTED`, inclusive com a comanda já fechada): 409 `TAP_DEVICE_REPORT_LATE`.
- Divergente e tardio são registrados como incidente (`order_payment_device_incidents`, documento criptografado) com evento de auditoria próprio (`TAP_DEVICE_REPORT_DIVERGENT` / `TAP_DEVICE_REPORT_LATE`). O pagamento, a reserva e o saldo **não mudam**, e nada é confirmado nem liberado. O mesmo retorno repetido não gera um segundo incidente. O OWNER vê os incidentes em `deviceIncidents` no detail do pagamento.

### 4. Conciliação (OWNER)

| Rota | Efeito |
|---|---|
| `GET /order/{id}/payments/{paymentId}` | Detalhe: NSU, autorização, metadados devolvidos (`merchantDocumentMasked`), conta enviada (`sentHandle`, `sentDocNumberMasked`), `handleMatches` / `documentMatches` e `deviceIncidents` |
| `POST …/{paymentId}/confirm` | Só de `DEVICE_REPORTED`. `CONFIRMED`: quita o valor. Ainda `PENDING`: 409 `TAP_DEVICE_REPORT_REQUIRED` |
| `POST …/{paymentId}/reject` `{ "reason" }` | `REJECTED`: o valor não entrou; libera a reserva |
| `POST …/{paymentId}/cancel` `{ "reason" }` | Só de `PENDING`. `CANCELED`: desistência; libera a reserva. Depois do retorno do app: 409 `TAP_CANCEL_NOT_ALLOWED` (confirme ou recuse) |

`handleMatches` e `documentMatches` comparam a conta enviada com a devolvida pelo app (`null` quando falta um dos lados). Eles são apenas informativos: nada é aprovado automaticamente. Antes de confirmar, o OWNER confere o NSU no extrato do InfinitePay. Documentos devolvidos pelo app aparecem sempre mascarados (4 últimos dígitos) em todas as respostas.

Erros: 409 `PAYMENT_NOT_PENDING`, `ORDER_NOT_OPEN`; 404 pagamento ou comanda de outro estabelecimento.

### Rota antiga

`POST /order/{orderId}/payments/infinitepay-tap` foi **removida**: responde sempre 410 `TAP_LEGACY_ROUTE_REMOVED`, sem ler o corpo nem registrar nada. Ela criava `DEVICE_REPORTED` sem início prévio, contornando o fluxo. Não tinha consumidores (o Mobile não a usa). Pagamentos antigos que ela gravou em `DEVICE_REPORTED` continuam conciliáveis.

## Auditoria

`order_audit_events` registra a remoção de item (snapshot do produto, quantidade, valores e motivo `?reason=`), a dispensa e a restauração da taxa, e cada etapa do Tap, inclusive os retornos recusados, tardios e divergentes. Não há registros retroativos.
