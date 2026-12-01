# CardOrder API — referência completa (consolidada)

O conteúdo deste documento foi incorporado ao manual oficial de integração **[mobile-api.md](mobile-api.md)**, para que exista uma única referência das rotas e não haja duas versões que possam se contradizer. A versão anterior continua no histórico do Git.

| Conteúdo antigo deste arquivo | Onde está agora |
|---|---|
| Convenções gerais e corpo de erro | [mobile-api.md §1](mobile-api.md#1-convenções-gerais) |
| Inventário completo das rotas | [mobile-api.md §2](mobile-api.md#2-catálogo-completo-de-rotas) |
| Autenticação, JWT, rate limit, recuperação de senha | [mobile-api.md §3](mobile-api.md#3-autenticação) |
| Contexto do estabelecimento (`X-Establishment-Id`) | [mobile-api.md §4](mobile-api.md#4-contexto-do-estabelecimento) |
| `/me`, estabelecimentos, vínculos, solicitações, usuários | [mobile-api.md §5](mobile-api.md#5-usuário-estabelecimentos-e-entrada-de-funcionários) |
| Perfil e troca de senha (`PATCH /me`, `POST /me/password`) | [mobile-api.md §5.8](mobile-api.md#58-perfil-e-senha--patch-me-e-post-mepassword-autenticado) e §3.3 (tokens) |
| Gestão de funcionários (`/establishments/{establishmentId}/members`) | [mobile-api.md §5.6](mobile-api.md#56-funcionários--establishmentsestablishmentidmembers-owner) |
| Taxa de serviço (`/establishments/{establishmentId}/service-fee`) | [mobile-api.md §5.7](mobile-api.md#57-taxa-de-serviço--establishmentsestablishmentidservice-fee) |
| Produtos, mesas, cartões, comandas e itens | [mobile-api.md §6](mobile-api.md#6-operação-produtos-mesas-cartões-e-comandas) |
| Histórico de pedidos (`GET /order/history`) | [mobile-api.md §6.5](mobile-api.md#65-histórico-de-pedidos--get-orderhistory-owner-e-waiter-ctx) |
| Cancelamento de comanda (`POST /order/cancel/{orderId}`) | [mobile-api.md §6.6](mobile-api.md#66-cancelamento-de-comanda--post-ordercancelorderid-owner-e-waiter-ctx) e [payments-api.md](payments-api.md#cancelamento-da-comanda-waiter-e-owner) |
| Estornos de pagamento (`/order/{orderId}/…/refunds`) | [mobile-api.md §7.9](mobile-api.md#79-estornos-owner-ctx) e [payments-api.md](payments-api.md#estornos-owner) |
| Financeiro e InfiniteTap | [mobile-api.md §7–8](mobile-api.md#7-contratos-financeiros) e [payments-api.md](payments-api.md) |
| Assinatura e Stripe | [mobile-api.md §9](mobile-api.md#9-assinaturas-e-stripe) |
| Dashboard (bruto, estornos e líquido) | [mobile-api.md §10](mobile-api.md#10-dashboard) |
| Enums e interfaces TypeScript | [mobile-api.md §11](mobile-api.md#11-dtos-tipos-typescript-e-enums) |
| Exemplos e tabela de erros | [mobile-api.md §12](mobile-api.md#12-erros-da-api) |
| Matriz de permissões | [mobile-api.md §13](mobile-api.md#13-matriz-de-permissões) |
| Fluxos operacionais | [mobile-api.md §15](mobile-api.md#15-fluxos-operacionais) |
| Pontos de atenção, lacunas e PRECISA VALIDAR | [mobile-api.md §16–17](mobile-api.md#16-funcionalidades-ausentes-e-limitações) |

## Rotas adicionadas depois da consolidação

Resumo de cada rota nova. O contrato completo (exemplos, tipos TypeScript e regras) fica só no [mobile-api.md](mobile-api.md).

### `GET /order/history` — histórico de pedidos

| Item | Valor |
|---|---|
| Permissão | OWNER e WAITER do estabelecimento do contexto (`X-Establishment-Id` ou vínculo único). Não exige assinatura operacional |
| Query | `startDate`, `endDate` (`yyyy-MM-dd`, inclusivos, pela data de criação), `status` (`OPEN`, `CLOSED`, `CANCELED`; um ou vários), `page` (padrão 0), `size` (padrão 20, máx. 100) |
| Ordem | `createdAt` decrescente, desempate pelo id |
| Resposta 200 | `{ content: OrderHistoryItem[], page, size, totalElements, totalPages, hasNext }`. Cada item: `orderId`, `status`, `tableNumber`, `cardCode`, `createdAt`, `closedAt`, `subtotalAmount`, `serviceFeePercentage`, `serviceFeeWaived`, `serviceFeeAmount`, `totalAmount`, `paidAmount`, `pendingAmount`, `balanceDue`, `legacyUntracked` |
| Erros | 400 `INVALID_DATE_RANGE`, `INVALID_PAGINATION`, `BAD_REQUEST` (formato), `ESTABLISHMENT_CONTEXT_REQUIRED`, `INVALID_ESTABLISHMENT_ID`; 401; 403 `MEMBERSHIP_REQUIRED`, `PERMISSION_DENIED` |
| Detalhes | [mobile-api.md §6.5](mobile-api.md#65-histórico-de-pedidos--get-orderhistory-owner-e-waiter-ctx) |

### Funcionários — `/establishments/{establishmentId}/members`

| Método e rota | Corpo | Sucesso |
|---|---|---|
| `GET /establishments/{establishmentId}/members` | — | 200 `EstablishmentMember[]` (`userId`, `name`, `email`, `role`, `userActive`), OWNERs primeiro, sem paginação |
| `PATCH /establishments/{establishmentId}/members/{userId}/role` | `{ "role": "OWNER" \| "WAITER" \| "KITCHEN" }` | 200 `EstablishmentMember`; mesmo papel = sem alteração |
| `DELETE /establishments/{establishmentId}/members/{userId}` | — | 204; apaga o vínculo e as solicitações de entrada do usuário neste estabelecimento, nunca a conta |

| Item | Valor |
|---|---|
| Permissão | Somente OWNER do estabelecimento do path, nas três rotas. Não exige assinatura operacional |
| Regra do OWNER | Pode haver mais de um; sempre resta pelo menos um OWNER com conta ativa. Operações simultâneas são serializadas por estabelecimento |
| Erros | 400 `INVALID_ROLE`, `VALIDATION_ERROR`, `BAD_REQUEST`; 401; 403 `PERMISSION_DENIED`; 404 `MEMBER_NOT_FOUND`; 409 `LAST_OWNER` |
| Detalhes | [mobile-api.md §5.6](mobile-api.md#56-funcionários--establishmentsestablishmentidmembers-owner) |

### Taxa de serviço — `/establishments/{establishmentId}/service-fee`

| Método e rota | Permissão | Corpo | Sucesso |
|---|---|---|---|
| `GET /establishments/{establishmentId}/service-fee` | OWNER, WAITER | — | 200 `{ "establishmentId", "serviceFeePercentage" }` |
| `PUT /establishments/{establishmentId}/service-fee` | OWNER, assinatura operacional | `{ "serviceFeePercentage": 12.5 }` | 200 com a configuração atualizada (2 casas) |

| Item | Valor |
|---|---|
| Validação | 0 a 100, até 2 casas, obrigatório; sem arredondar a entrada; `0` desativa a cobrança |
| Efeito nos pedidos | Cada comanda grava o percentual na abertura (snapshot). A alteração vale só para as comandas abertas depois dela; abertas, fechadas, pagamentos e histórico não são recalculados. Comandas abertas antes desta versão sem percentual gravado são congeladas no percentual que já usavam |
| Persistência | `establishments.default_service_fee_percentage` (já existente, `numeric(5,2) NOT NULL DEFAULT 0.00`) e `orders.service_fee_percentage` + `service_fee_percentage_frozen` (V5). Sem migration nova |
| Erros | 400 `VALIDATION_ERROR`, `BAD_REQUEST`; 401; 403 `PERMISSION_DENIED`, `SUBSCRIPTION_INACTIVE` (só no PUT) |
| Detalhes | [mobile-api.md §5.7](mobile-api.md#57-taxa-de-serviço--establishmentsestablishmentidservice-fee) |

### `POST /order/cancel/{orderId}` — cancelamento de comanda

| Item | Valor |
|---|---|
| Permissão | OWNER e WAITER do estabelecimento do contexto (`X-Establishment-Id` ou vínculo único). Não exige assinatura operacional |
| Corpo | Opcional: `{ "reason": "texto" }`, até 255 caracteres |
| Resposta 200 | `orderId`, `status` (`CANCELED`), `tableNumber`, `cardCode`, `createdAt`, `canceledAt`, `canceledByUserId`, `canceledByName`, `cancelReason`, `subtotalAmount`, `serviceFeePercentage`, `serviceFeeWaived`, `serviceFeeAmount`, `totalAmount` |
| Transição | Só `OPEN → CANCELED`. Já cancelada: 200 com o cancelamento original (idempotente). Fechada: 409 `ORDER_CLOSED` |
| Financeiro | Recusa com pagamento `CONFIRMED` (409 `ORDER_HAS_CONFIRMED_PAYMENTS`) ou tentativa `PENDING`/`DEVICE_REPORTED` (409 `ORDER_HAS_PENDING_PAYMENTS`). Não estorna nem apaga nada; mesmo lock dos pagamentos |
| Mesa e cartão | Livres na hora (a ocupação só considera comandas `OPEN`); cartão continua cadastrado; a comanda mantém as referências |
| Persistência | V12: `orders.canceled_at`, `canceled_by`, `cancel_reason` (aditiva) |
| Erros | 400 `VALIDATION_ERROR`, `BAD_REQUEST`, `ESTABLISHMENT_CONTEXT_REQUIRED`, `INVALID_ESTABLISHMENT_ID`; 401; 403 `MEMBERSHIP_REQUIRED`, `PERMISSION_DENIED`; 404 `NOT_FOUND`; 409 `ORDER_CLOSED`, `ORDER_HAS_CONFIRMED_PAYMENTS`, `ORDER_HAS_PENDING_PAYMENTS` |
| Detalhes | [mobile-api.md §6.6](mobile-api.md#66-cancelamento-de-comanda--post-ordercancelorderid-owner-e-waiter-ctx) |

### Estornos de pagamento

| Método e rota | Corpo | Sucesso |
|---|---|---|
| `POST /order/{orderId}/payments/{paymentId}/refunds` | `{ "amount"?, "reason", "clientRequestId"? }` | 201 `Refund` `PENDING`; 200 se repetição |
| `GET /order/{orderId}/payments/{paymentId}/refunds` | — | 200 `Refund[]` |
| `GET /order/{orderId}/refunds` | — | 200 `Refund[]` |
| `POST /order/{orderId}/refunds/{refundId}/confirm` | `{ "providerReference"? }` | 200 `Refund` `CONFIRMED` |
| `POST /order/{orderId}/refunds/{refundId}/fail` | `{ "reason" }` | 200 `Refund` `FAILED` |
| `POST /order/{orderId}/refunds/{refundId}/cancel` | `{ "reason"? }` | 200 `Refund` `CANCELED` |

| Item | Valor |
|---|---|
| Permissão | Somente OWNER do estabelecimento do contexto (`X-Establishment-Id`), nas seis rotas. WAITER vê só os totais no resumo |
| Modelo | Manual: o CardOrder registra, e o estorno é feito em dinheiro ou no app/suporte InfinitePay. O Tap não tem API de estorno documentada e o Backend nunca chama a InfinitePay. `PENDING` não é dinheiro devolvido; só `CONFIRMED` conta |
| Regras | Só pagamento `CONFIRMED` de comanda `CLOSED`; parciais múltiplos até o valor pago; uma pendência por pagamento; comanda e pagamento original nunca mudam |
| Resumo e histórico | Novos campos: `refundedAmount`, `pendingRefundAmount`, `netPaidAmount`, `refundableAmount` (resumo), os três primeiros por pagamento e no histórico |
| Persistência | V13: tabela `order_payment_refunds` (aditiva) |
| Erros | 400 `VALIDATION_ERROR`, `BAD_REQUEST`; 403 `PERMISSION_DENIED`, `MEMBERSHIP_REQUIRED`; 404 `NOT_FOUND`; 409 `REFUND_ORDER_NOT_CLOSED`, `REFUND_PAYMENT_NOT_CONFIRMED`, `REFUND_PENDING_EXISTS`, `REFUND_EXCEEDS_AVAILABLE`, `NOTHING_TO_REFUND`, `REFUND_NOT_PENDING`, `IDEMPOTENCY_KEY_REUSED` |
| Detalhes | [mobile-api.md §7.9](mobile-api.md#79-estornos-owner-ctx) |

### Perfil e senha do usuário autenticado

| Método e rota | Corpo | Sucesso |
|---|---|---|
| `PATCH /me` | `{ "name": "texto", "email"?: "igual ao atual" }` | 200 `MeResponse` (mesmo formato de `GET /me`) |
| `POST /me/password` | `{ "currentPassword", "newPassword" }` | 204 sem corpo |

| Item | Valor |
|---|---|
| Permissão | Qualquer usuário autenticado, sempre sobre si mesmo (usuário do token, sem `userId` no path ou corpo) |
| Perfil | Só `name` (1 a 100 caracteres). E-mail diferente → 400 `EMAIL_CHANGE_NOT_SUPPORTED` (sem verificação de e-mail no projeto). Outros campos → 400 `PROFILE_FIELD_NOT_EDITABLE` |
| Senha | Exige a atual; nova com 6 a 72 caracteres e até 72 bytes, diferente da atual; BCrypt; limite de tentativas por usuário (mesma janela do login) |
| Tokens | A troca de senha (e a redefinição por e-mail) grava `users.password_changed_at` (V14). Todo JWT com `iat` anterior passa a responder 401 `TOKEN_INVALID`, inclusive o da requisição: o usuário entra de novo |
| Erros | 400 `VALIDATION_ERROR`, `BAD_REQUEST`, `PROFILE_FIELD_NOT_EDITABLE`, `EMAIL_CHANGE_NOT_SUPPORTED`, `CURRENT_PASSWORD_INCORRECT`, `NEW_PASSWORD_SAME_AS_CURRENT`; 401 `TOKEN_*`; 403 `USER_INACTIVE`; 429 `RATE_LIMITED` |
| Detalhes | [mobile-api.md §5.8](mobile-api.md#58-perfil-e-senha--patch-me-e-post-mepassword-autenticado) |

### Cozinha, notificações e tempo real (V15)

| Método e rota | Permissão | Sucesso |
|---|---|---|
| `POST /establishments/{establishmentId}/kitchen` | OWNER, assinatura operacional | 201 `Kitchen`; 409 `KITCHEN_ALREADY_EXISTS` |
| `GET /establishments/{establishmentId}/kitchen` | OWNER, WAITER, KITCHEN | 200 `Kitchen`; 404 `KITCHEN_NOT_FOUND` |
| `GET /establishments/{establishmentId}/kitchen/tickets` | OWNER, KITCHEN | 200 página de `KitchenTicket` (`status`, `page`, `size`, `direction`) |
| `GET /establishments/{establishmentId}/kitchen/tickets/{ticketId}` | OWNER, KITCHEN | 200 `KitchenTicket`; 404 `KITCHEN_TICKET_NOT_FOUND` |
| `PATCH /establishments/{establishmentId}/kitchen/tickets/{ticketId}/status` | OWNER, KITCHEN | 200 `KitchenTicket`; 400 `INVALID_TICKET_STATUS`; 409 `INVALID_TICKET_TRANSITION`, `KITCHEN_TICKET_CANCELED` |
| `GET /notifications` | próprio usuário (ctx) | 200 página de `AppNotification` + `unreadCount` |
| `GET /notifications/unread-count` | próprio usuário (ctx) | 200 `{ unreadCount }` |
| `POST /notifications/{notificationId}/read` | próprio usuário (ctx) | 200 `AppNotification`; 404 `NOTIFICATION_NOT_FOUND` |
| `POST /notifications/read-all` | próprio usuário (ctx) | 200 `{ unreadCount: 0 }` |
| `WS /ws` (STOMP) | JWT no frame CONNECT | `/topic/establishments/{id}/kitchen` (OWNER, KITCHEN), `/user/queue/notifications` (próprio) |

Mudanças em rotas existentes: `POST /order/items` aceita `items[].notes` (opcional, até 255) e gera o ticket da cozinha; `POST /order/cancel/{orderId}` cancela os tickets ainda em produção; `PATCH .../members/{userId}/role` aceita `KITCHEN`; o papel `KITCHEN` recebe 403 nas rotas do PDV. Detalhes: [kitchen-realtime.md](kitchen-realtime.md) e [mobile-api.md §19](mobile-api.md#19-cozinha-notificações-e-tempo-real).
