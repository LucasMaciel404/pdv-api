# Cozinha (KDS), notificações e tempo real

Contrato do módulo de cozinha do CardOrder: criação da cozinha, papel KITCHEN, tickets de produção, estados de preparo, notificações persistentes e o canal de tempo real (STOMP sobre WebSocket). O Backend é a fonte da verdade: o tempo real só avisa, e tudo pode ser recuperado pela API REST.

- Migration: **V15** (`V15__kitchen_and_notifications.sql`), aditiva. Ela recria o CHECK de papéis de `user_establishments` com `KITCHEN` e cria `kitchens`, `kitchen_tickets`, `kitchen_ticket_items` e `notifications`. As migrations V1–V14 não foram alteradas.
- Dependência nova: `spring-boot-starter-websocket`, com broker simples em memória e sem Redis.
- Datas em ISO-8601 UTC (`Instant`), por exemplo `2026-12-01T21:42:10.123456Z`.

## 1. Papéis

O papel vale por estabelecimento (`UserEstablishment.role`) e é sempre resolvido pelo servidor.

| Funcionalidade | OWNER | WAITER | KITCHEN |
|---|---|---|---|
| Criar a cozinha | sim (assinatura operacional) | não (403) | não (403) |
| Consultar a cozinha (`GET .../kitchen`) | sim | sim | sim |
| Fila e detalhes de tickets | sim | não (403) | sim |
| Mudar o estado de um ticket | sim | não (403) | sim |
| Enviar itens (gera ticket) | sim | sim | não (403) |
| Notificações próprias | sim | sim | sim |
| Tempo real: fila da cozinha | sim | não | sim |
| Tempo real: notificações próprias | sim | sim | sim |
| Comandas, produtos, mesas, cartões, histórico, pagamentos, dashboard, membros, assinaturas, configurações | conforme as regras atuais | conforme as regras atuais | **não (403)** |

O OWNER atribui o papel por `PATCH /establishments/{establishmentId}/members/{userId}/role` com `{"role":"KITCHEN"}`. As regras anteriores continuam valendo: pode haver vários OWNERs, o último OWNER ativo é protegido (409 `LAST_OWNER`) e os vínculos com outros estabelecimentos não mudam. A entrada de um funcionário continua pela solicitação de entrada (o aceite cria WAITER); depois o OWNER troca o papel para KITCHEN.

`GET /me` devolve `role: "KITCHEN"` no vínculo. O Mobile direciona essa conta para a tela da cozinha.

## 2. Cozinha do estabelecimento

| Método e rota | Permissão | Corpo | Sucesso | Erros |
|---|---|---|---|---|
| `POST /establishments/{establishmentId}/kitchen` | OWNER, assinatura operacional | opcional `{ "name": "Cozinha" }` (até 100; vazio = "Cozinha") | 201 `Kitchen` | 403 `PERMISSION_DENIED`/`SUBSCRIPTION_INACTIVE`; 409 `KITCHEN_ALREADY_EXISTS` |
| `GET /establishments/{establishmentId}/kitchen` | OWNER, WAITER, KITCHEN | — | 200 `Kitchen` | 403; 404 `KITCHEN_NOT_FOUND` |

```ts
interface Kitchen { id: string; establishmentId: string; name: string; createdAt: string; }
```

Regras:

- Cada estabelecimento tem no máximo uma cozinha. A regra é garantida pelo índice único `uk_kitchens_establishment` e pelo lock do estabelecimento na criação.
- Sem cozinha, o estabelecimento funciona como antes: `POST /order/items` não gera ticket.

## 3. Tickets de produção

Cada chamada bem-sucedida de `POST /order/items` (rota existente, sem rota nova de envio) gera **um ticket** com os itens daquele envio, na mesma transação da inclusão. Um envio posterior para a mesma comanda gera outro ticket, só com os itens novos.

Mudanças no `POST /order/items` (compatíveis):

- `items[].notes` é opcional: observação para a cozinha, até 255 caracteres. Espaços nas pontas são removidos e um texto em branco vira `null`. Acima de 255 a resposta é 400 `VALIDATION_ERROR`. A observação fica só no ticket e não altera o item da comanda.
- Itens repetidos no mesmo envio (mesmo produto e mesma observação) são somados no ticket.
- Quem enviou é sempre o usuário do token, nunca um campo do corpo.
- Se a inclusão falhar (produto inativo, mesa ocupada etc.), nenhum ticket é criado e nada é publicado.

```ts
type KitchenTicketStatus = 'RECEIVED' | 'IN_PREPARATION' | 'READY' | 'CANCELED';

interface KitchenTicket {
  id: string;
  ticketNumber: number;        // sequencial por cozinha; ordem da fila
  orderId: string;
  establishmentId: string;
  tableNumber: number | null;  // snapshot no envio
  cardCode: string | null;     // snapshot no envio
  sentByUserId: string;
  sentByName: string;          // snapshot no envio
  sentAt: string;
  status: KitchenTicketStatus;
  statusChangedAt: string;     // use para descartar eventos antigos
  preparationStartedAt: string | null;
  readyAt: string | null;
  canceledAt: string | null;
  items: { productId: string | null; productName: string; quantity: number; notes: string | null }[];
}
```

O snapshot guarda nome do produto, quantidade, observação, mesa, cartão e nome de quem enviou. Renomear ou desativar o produto depois não altera o ticket.

### Rotas

| Método e rota | Permissão | Parâmetros | Sucesso |
|---|---|---|---|
| `GET /establishments/{establishmentId}/kitchen/tickets` | OWNER, KITCHEN | `status` (repetível; padrão `RECEIVED` e `IN_PREPARATION`), `page` (0..), `size` (1–100, padrão 50), `direction` (`ASC` padrão = ordem de chegada; `DESC` = mais recentes) | 200 `{ content: KitchenTicket[], page, size, totalElements, totalPages, hasNext }` |
| `GET /establishments/{establishmentId}/kitchen/tickets/{ticketId}` | OWNER, KITCHEN | — | 200 `KitchenTicket` |
| `PATCH /establishments/{establishmentId}/kitchen/tickets/{ticketId}/status` | OWNER, KITCHEN | corpo `{ "status": "IN_PREPARATION" \| "READY" }` | 200 `KitchenTicket` |

Ordenação: a fila é ordenada por `ticketNumber`, gerado pelo contador da cozinha com a linha travada. Dois envios simultâneos recebem números distintos e consecutivos (garantido também por `uk_kitchen_tickets_number`). A ordem não depende da chegada das respostas no Mobile.

Consultas: são sempre 2 consultas, mais a contagem quando necessária (ids da página e tickets com itens em um só `join fetch`), seja qual for o tamanho da fila. Os índices são `ix_kitchen_tickets_queue (kitchen_id, status, ticket_number)` e `ix_kitchen_tickets_order (order_id)`.

### Estados

| De → para | Permitido | Observação |
|---|---|---|
| RECEIVED → IN_PREPARATION | sim | grava `preparationStartedAt` e quem iniciou |
| RECEIVED → READY | sim | preparo imediato (ex.: bebida) |
| IN_PREPARATION → READY | sim | grava `readyAt` e quem finalizou; **cria a notificação** |
| mesmo estado | 200, nada muda | idempotente: retentativa ou dois dispositivos |
| READY → qualquer outro | 409 `INVALID_TICKET_TRANSITION` | READY é final |
| CANCELED → qualquer outro | 409 `KITCHEN_TICKET_CANCELED` | CANCELED é final |
| para RECEIVED ou CANCELED pela API | 400 `INVALID_TICKET_STATUS` | cancelamento só pela comanda |

O ticket é travado (`SELECT ... FOR UPDATE`) durante a mudança. Duas mudanças simultâneas são serializadas: a segunda vê o estado da primeira. Com dois READY simultâneos, a segunda chamada é idempotente.

Cancelamento: `POST /order/cancel/{orderId}` (rota existente) muda para CANCELED os tickets da comanda ainda em RECEIVED ou IN_PREPARATION, na mesma transação. Tickets READY continuam READY, porque o preparo já terminou.

Erros comuns: 400 `VALIDATION_ERROR` (status ausente ou paginação inválida), 400 `BAD_REQUEST` (valor desconhecido); 401; 403 `PERMISSION_DENIED` (WAITER) ou sem vínculo; 404 `KITCHEN_NOT_FOUND`, `KITCHEN_TICKET_NOT_FOUND` (inclusive ticket de outro estabelecimento).

## 4. Notificações

Hoje existe um tipo: `ORDER_READY`. Quando um ticket passa para READY, o servidor cria, na mesma transação, uma notificação para **quem enviou aquele ticket** (`sentBy`). Nenhum outro garçom é notificado. Cada ticket guarda o próprio responsável: uma comanda com envios de garçons diferentes notifica cada um pelo seu ticket.

Não há duplicidade: a transição para READY acontece uma única vez (ticket travado), há verificação antes de gravar e o índice único `uk_notifications_ticket_event (recipient_user_id, type, ticket_id)` reforça a regra.

```ts
interface AppNotification {
  id: string;
  type: 'ORDER_READY';
  establishmentId: string;
  ticketId: string | null;
  ticketNumber: number | null;
  orderId: string | null;
  tableNumber: number | null;
  cardCode: string | null;   // abre a comanda por GET /order/by-card/{cardCode}
  message: string;           // ex.: "Pedido #12 pronto - Mesa 4 - Cartão 04A1."
  createdAt: string;
  readAt: string | null;
  read: boolean;
}
```

Todas as rotas usam o estabelecimento do contexto (`X-Establishment-Id`, obrigatório para quem tem mais de um vínculo) e só tratam as notificações do usuário do token.

| Método e rota | Parâmetros | Sucesso |
|---|---|---|
| `GET /notifications` | `unreadOnly` (padrão false), `page` (0..), `size` (1–100, padrão 20) | 200 `{ content: AppNotification[], page, size, totalElements, totalPages, hasNext, unreadCount }`, mais recentes primeiro |
| `GET /notifications/unread-count` | — | 200 `{ unreadCount }` |
| `POST /notifications/{notificationId}/read` | — | 200 `AppNotification` (idempotente) |
| `POST /notifications/read-all` | — | 200 `{ unreadCount: 0 }` |

Notificação de outro usuário ou de outro estabelecimento: 404 `NOTIFICATION_NOT_FOUND`.

## 5. Tempo real (STOMP sobre WebSocket)

| Item | Valor |
|---|---|
| Endpoint | `ws(s)://<host>/ws`, WebSocket nativo, sem SockJS |
| Protocolo | STOMP 1.2 (`@stomp/stompjs` no Mobile) |
| Autenticação | header `Authorization: Bearer <jwt>` **no frame CONNECT** (`connectHeaders`). Nunca na URL, query string ou subprotocolo |
| Validação | a mesma do HTTP: assinatura, expiração, usuário ativo e revogação pela troca de senha |
| Heartbeat | `heart-beat:10000,10000`. O broker confere a cada 10 s: com a conexão ociosa, o `\n` do servidor chega em até ~20 s (medido no teste de formato no fio). O cliente considera a conexão morta após 35 s sem nada |
| Formato | cada frame chega numa mensagem de texto, terminado em NUL; o heartbeat é `\n`. O Mobile lê até o NUL (sem depender de `content-length` nem de `TextDecoder`) |
| Cliente → servidor | nenhum SEND é aceito: as ações usam a API REST |

### Destinos

| Destino (SUBSCRIBE) | Quem pode | Eventos |
|---|---|---|
| `/topic/establishments/{establishmentId}/kitchen` | OWNER e KITCHEN **daquele** estabelecimento (conferido no banco a cada SUBSCRIBE) | `KitchenTicketEvent` |
| `/user/queue/notifications` | qualquer usuário autenticado; cada sessão recebe só as próprias notificações | `NotificationEvent` |

Qualquer outro destino é recusado com `DESTINATION_NOT_ALLOWED`. Isso inclui `/queue/...` direto e `/user/{outro}/...`.

```ts
interface KitchenTicketEvent {
  event: 'TICKET_CREATED' | 'TICKET_UPDATED';
  establishmentId: string;
  ticket: KitchenTicket;     // ticket completo
  occurredAt: string;
}

interface NotificationEvent {
  event: 'NOTIFICATION_CREATED' | 'NOTIFICATION_READ' | 'NOTIFICATIONS_READ_ALL';
  establishmentId: string;   // ignore eventos de outro estabelecimento que não o ativo
  notification: AppNotification | null;  // null em NOTIFICATIONS_READ_ALL
  unreadCount: number;       // não lidas no estabelecimento após a operação
  occurredAt: string;
}
```

Garantias do servidor:

- Os eventos só são publicados **depois do commit**. Uma operação que falhou ou foi desfeita nunca chega aos dispositivos.
- O evento traz o ticket completo. O cliente substitui o ticket pelo `id` (sem duplicar) e ignora um evento cujo `statusChangedAt` seja mais antigo que o já exibido.
- A fila e as notificações estão no banco. Um evento perdido (aparelho desconectado) é recuperado pela API.

### Recusas

Uma recusa gera um frame `ERROR` com o código no header `message`, e o servidor encerra a sessão.

| Código | Quando |
|---|---|
| `TOKEN_MISSING` | CONNECT sem `Authorization` |
| `TOKEN_INVALID` | token malformado, assinatura inválida, usuário inexistente, token anterior à troca de senha, esquema diferente de `Bearer` |
| `TOKEN_EXPIRED` | token expirado no CONNECT, ou expirado desde o CONNECT ao fazer um SUBSCRIBE |
| `USER_INACTIVE` | conta desativada |
| `UNAUTHENTICATED` | SUBSCRIBE sem CONNECT autenticado |
| `PERMISSION_DENIED` | fila da cozinha sem papel OWNER/KITCHEN naquele estabelecimento |
| `DESTINATION_NOT_ALLOWED` | destino fora da lista |
| `SEND_NOT_ALLOWED` | qualquer frame SEND |

Com `TOKEN_EXPIRED` ou `TOKEN_INVALID`, o Mobile não deve reconectar em laço: o fluxo é o mesmo do 401 (novo login). Com `PERMISSION_DENIED` (papel removido, por exemplo), o Mobile recarrega o `/me`.

### Reconexão (obrigatória no cliente)

1. Reconectar automaticamente com espera crescente, quando a conexão cair ou o app voltar ao primeiro plano.
2. Depois de cada CONNECTED, refazer os SUBSCRIBE e **buscar o estado atual pela API**: `GET .../kitchen/tickets` e `GET /notifications/unread-count`.
3. Mesclar por `id`, sem duplicar. Um evento que chegue durante a busca é aplicado pela regra do `statusChangedAt`.

## 6. Transações e concorrência

| Operação | Garantia |
|---|---|
| Inclusão de itens + ticket | mesma transação; locks na ordem mesa → cartão → cozinha (numeração) |
| Mudança de estado + notificação | mesma transação, com o ticket travado |
| Cancelamento da comanda + tickets | mesma transação, com a comanda e depois os tickets ativos travados (em ordem de id) |
| Criação da cozinha | estabelecimento travado + índice único |
| Publicação em tempo real | `@TransactionalEventListener(AFTER_COMMIT)` |

## 7. Limitações da primeira versão

- **Notificação só dentro do aplicativo.** Não há push remoto (FCM/APNs): o aviso chega enquanto o app está aberto e conectado. O histórico fica na API e aparece ao reabrir o app.
- **Broker em memória.** Com mais de uma instância do Backend, um evento só chega aos clientes conectados na mesma instância. Escalar horizontalmente exigirá um broker externo (STOMP relay ou Redis pub/sub). Os dados não se perdem: o cliente se recupera pela API.
- **Permissão no SUBSCRIBE.** Um usuário que perde o papel KITCHEN continua recebendo eventos daquela inscrição até reconectar. As ações REST são recusadas imediatamente.
- **Remoção de item depois do envio.** `DELETE /order/items/{id}` não altera tickets já enviados; a cozinha vê o envio original.
- **Sem edição de ticket nem retorno de READY.** Um READY por engano exige um novo envio.
- **Origens do WebSocket.** O padrão é `*` (`realtime.allowed-origin-patterns`). O token não é cookie, então outra origem não consegue se autenticar sozinha. Em produção, a lista pode ser restringida.
- **Logs.** Não habilite TRACE em `org.springframework.web.socket`/`org.springframework.messaging` em produção: nesse nível o frame CONNECT (com o token) pode ser registrado.

## 8. Integração futura com impressoras

A impressão térmica não faz parte desta versão. O ticket já é um registro independente da tela (snapshot de mesa, cartão, quem enviou, horário, número sequencial, itens, quantidades e observações). Por isso, um futuro serviço de impressão (Bluetooth/ESC-POS no dispositivo, ou um agente de impressão) pode:

- consumir o mesmo evento `TICKET_CREATED` ou consultar a fila pela API;
- formatar o ticket no próprio driver, sem depender do modelo de dados de um fabricante.

Nenhuma tabela ou rota está acoplada a uma tecnologia de impressão. Um eventual controle de "impresso em" deve ser uma tabela própria, sem alterar `kitchen_tickets`.
