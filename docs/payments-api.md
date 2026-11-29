# Pagamentos de comanda e InfiniteTap — contrato da API

Contrato implementado no Backend do CardOrder: `ceb5073` mais as alterações locais ainda não commitadas (cancelamento V12, estornos V13). Exige as migrations até a V14.
O Swagger (`/swagger-ui/index.html`) traz as mesmas rotas com resumo e códigos de erro.

Este documento detalha o módulo financeiro. O manual geral de integração, com todas as rotas, tipos TypeScript, tabela de erros e checklist, é o [mobile-api.md](mobile-api.md); os dois descrevem os mesmos contratos.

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

- `subtotal`: soma de `preço congelado do item × quantidade`.
- `serviceFeePercentage`: o percentual gravado na comanda na abertura (snapshot da configuração do estabelecimento, ver [mobile-api.md §5.7](mobile-api.md#57-taxa-de-serviço--establishmentsestablishmentidservice-fee)). Comanda aberta antes do snapshot e ainda sem percentual gravado: a configuração atual (ausente = 0), até ser congelada no primeiro pagamento, no fechamento ou na próxima alteração da taxa.
- `serviceFeeAmount`: 0 com a taxa dispensada; senão `subtotal × percentual / 100`, 2 casas, `HALF_UP`. `total = subtotal + serviceFeeAmount`.
- Comanda fechada: subtotal, percentual, taxa e total são os valores gravados no fechamento.
- `paidAmount`: soma dos `CONFIRMED`.
- `pendingAmount`: soma dos `PENDING` e `DEVICE_REPORTED`. Esse valor fica reservado e impede cobrança duplicada.
- `balanceDue = total − paidAmount` (0 quando `legacyUntracked` ou com a comanda `CANCELED`); `availableToPay = total − paidAmount − pendingAmount` com a comanda aberta e 0 com ela fechada (limite de um novo pagamento).
- `canClose`: comanda aberta, sem reservas e com saldo zero. `POST /order/close/{id}` responde 409 `BALANCE_DUE` caso contrário.
- `legacyUntracked: true`: comanda fechada antes do módulo de pagamentos; `balanceDue` 0 e lista vazia.
- Estornos (V13): `refundedAmount` (estornos `CONFIRMED`, devolvidos), `pendingRefundAmount` (estornos `PENDING`, ainda não devolvidos), `netPaidAmount = paidAmount − refundedAmount` e `refundableAmount = paidAmount − refundedAmount − pendingRefundAmount`. `paidAmount` continua sendo o recebido; cada item de `payments[]` traz os mesmos três campos do pagamento. Estorno pendente não é `pendingAmount`.
- O WAITER recebe os mesmos totais, mas `payments` traz só os pagamentos em dinheiro.

### Formatos

- Valores monetários: número JSON em reais com 2 casas (`27.50`), calculados pelo servidor com `HALF_UP`. Na entrada, no máximo 10 dígitos inteiros e 2 decimais; valores com mais casas voltam 400 `VALIDATION_ERROR`.
- Percentuais: número de 0 a 100 com 2 casas (`10.00` = 10%).
- Datas: ISO-8601. `createdAt`, `confirmedAt`, `rejectedAt` dos pagamentos são instantes em UTC (`2026-11-28T17:31:36.123Z`).
- Estados de pagamento: `PENDING`, `DEVICE_REPORTED`, `CONFIRMED`, `REJECTED`, `CANCELED`. Só `CONFIRMED` quita; `PENDING` e `DEVICE_REPORTED` reservam.
- Modalidade (`method`): `CASH`, `INFINITEPAY_TAP`. Provedor (`provider`): `MANUAL`, `INFINITEPAY`.
- Erros seguem `{ status, code, message, path, timestamp, fields }`.

### Objeto de pagamento (`payments[]` e `GET …/payments/{paymentId}`)

```json
{
  "id": "…", "method": "INFINITEPAY_TAP", "provider": "INFINITEPAY", "status": "DEVICE_REPORTED",
  "amount": 17.50, "receivedAmount": null, "changeAmount": null,
  "transactionNsu": "…", "authorizationCode": "A1B2",
  "createdByName": "Ana", "createdAt": "…", "confirmedAt": null, "rejectedAt": null, "rejectionReason": null,
  "tapPaymentMethod": "CREDIT", "installments": 3, "reportedOrderId": "…", "cardBrand": "visa",
  "deviceUserId": "…", "deviceAccessId": "…", "merchantHandle": "meu_bar",
  "merchantDocumentMasked": "**********0144", "deviceWarning": null,
  "sentHandle": "meu_bar", "sentDocNumberMasked": "**********0144",
  "handleMatches": true, "documentMatches": true,
  "deviceIncidents": []
}
```

Dinheiro: `receivedAmount` e `changeAmount` preenchidos e os campos do Tap nulos. `deviceIncidents` só tem itens para Tap (veja o retorno do dispositivo).

## Dispensa da taxa de serviço (OWNER)

```http
PUT /order/{orderId}/service-fee-waiver
{ "waived": true }
```

- Dispensa (`true`) ou restaura (`false`) a taxa da comanda aberta; auditado (`SERVICE_FEE_WAIVED` / `SERVICE_FEE_RESTORED`).
- Resposta: o resumo financeiro recalculado (`serviceFeeWaived`, `serviceFeeAmount` 0, `total`).
- Erros: 403 WAITER; 409 `PAYMENTS_EXCEED_TOTAL` (o novo total ficaria abaixo do pago + reservado), `ORDER_NOT_OPEN`.

## Fechamento (WAITER e OWNER)

```http
POST /order/close/{orderId}
```

- Só fecha com saldo zero e sem reservas (`canClose: true`): pagamentos `CONFIRMED` somam exatamente o total.
- Congela subtotal, percentual, taxa e total; libera a mesa e o cartão. Resposta 204 sem corpo.
- Erros: 409 `BALANCE_DUE` (saldo ou reserva); 409 `CONFLICT` se a comanda já não estiver aberta; 404 comanda de outro estabelecimento ou inexistente.
- Fechar não registra pagamento: o Mobile registra os pagamentos antes e consulta `canClose`.

## Cancelamento da comanda (WAITER e OWNER)

```http
POST /order/cancel/{orderId}
{ "reason": "Cliente desistiu" }
```

Restrições financeiras (detalhes do contrato em [mobile-api.md §6.6](mobile-api.md#66-cancelamento-de-comanda--post-ordercancelorderid-owner-e-waiter-ctx)):

- Pagamento `CONFIRMED` (dinheiro ou Tap conciliado) → 409 `ORDER_HAS_CONFIRMED_PAYMENTS`. O cancelamento não estorna nada; venda paga fica para o estorno.
- Tentativa `PENDING` ou `DEVICE_REPORTED` → 409 `ORDER_HAS_PENDING_PAYMENTS`. Resolva a tentativa antes: conciliar, recusar ou cancelar.
- `REJECTED` e `CANCELED` são terminais e não impedem o cancelamento.
- Nenhum pagamento ou tentativa é apagado ou alterado. A InfinitePay não é chamada.
- A comanda é travada com o mesmo lock das rotas de pagamento: confirmação e cancelamento simultâneos nunca deixam uma comanda paga e cancelada.
- Depois do cancelamento, toda rota de pagamento e a dispensa da taxa respondem 409 `ORDER_NOT_OPEN`.
- Um retorno tardio do app InfinitePay de uma tentativa cancelada continua virando incidente `LATE`, mesmo com a comanda cancelada.
- O resumo financeiro (`GET /order/{orderId}/payments`) continua disponível: valores gravados no cancelamento, `balanceDue` 0, `availableToPay` 0 e `canClose` false.

## Dinheiro

```http
POST /order/{orderId}/payments/cash
{ "amount": 10.00, "receivedAmount": 20.00, "clientRequestId": "uuid opcional" }
```

- `amount` ausente = todo o saldo disponível. O troco é `receivedAmount − amount`.
- O pagamento nasce `CONFIRMED` (dinheiro não passa por conciliação). Não exige assinatura operacional.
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

## Estornos (OWNER)

Contrato completo em [mobile-api.md §7.9](mobile-api.md#79-estornos-owner-ctx). Resumo financeiro:

**Limitação da InfinitePay.** A integração do Tap é apenas o deep link de cobrança (`infinitepaydash://infinitetap-app`), sem chave de API. Não há operação de estorno documentada para ela, e o Backend não tem cliente nem credencial da InfinitePay. Por isso o CardOrder **não executa nem verifica** estornos de Tap: o lojista estorna no app ou no suporte da InfinitePay e o OWNER confirma no CardOrder. Nenhuma chamada à InfinitePay é feita.

**Fluxo (dinheiro e Tap):** solicitar (`PENDING`, reserva o valor) → devolver fora do sistema → confirmar (`CONFIRMED`, o único estado que conta como devolvido). Alternativas: `fail` (não realizado, motivo obrigatório) ou `cancel` (desistência). As duas liberam a reserva.

- Só pagamentos `CONFIRMED` de comandas `CLOSED`. A comanda continua `CLOSED`.
- Vários estornos parciais: `CONFIRMED + PENDING` nunca passa do `amount` do pagamento. Uma solicitação pendente por pagamento de cada vez.
- O pagamento original nunca é alterado: `amount`, `receivedAmount`, `changeAmount`, NSU e status ficam como foram registrados. Dinheiro recebido e dinheiro devolvido ficam separados (`paidAmount` × `refundedAmount`).
- Registro: valor, meio original, motivo, quem solicitou e quando, quem confirmou ou encerrou e quando, e a `providerReference` informada pelo OWNER (não verificada).
- Idempotência: `clientRequestId` na solicitação. Confirmar, falhar ou cancelar de novo no mesmo estado devolve o estado atual.
- Concorrência: o mesmo lock da comanda das rotas de pagamento. O banco garante valor positivo, uma pendência por pagamento e `clientRequestId` único por estabelecimento.
- Respostas: `requiresExternalConfirmation: true`, `settlementMode` (`MANUAL_CASH` ou `MANUAL_INFINITEPAY`) e `moneyReturned` (`true` só em `CONFIRMED`).
- Dashboard: `revenue` continua bruto. `refundedAmount` soma os estornos `CONFIRMED` das comandas fechadas no período, e `netRevenue = revenue − refundedAmount`. `pendingRefundAmount` é só informativo, e `FAILED`/`CANCELED` não contam.

## Auditoria

`order_audit_events` registra a remoção de item (snapshot do produto, quantidade, valores e motivo `?reason=`), a dispensa e a restauração da taxa, e cada etapa do Tap, inclusive os retornos recusados, tardios e divergentes. Não há registros retroativos.
