# Arquitetura de Integração — Assinatura do Bokka via Asaas (Ponta 1)

Especificação técnica completa para o **Backend** implementar a cobrança de assinaturas recorrentes do próprio Bokka (**Planos Start, Pro e Master**) usando a API v3 do **Asaas**.

> [!IMPORTANT]
> **Escopo estrito (Ponta 1):** este documento cobre **exclusivamente** a assinatura do SaaS Bokka (clínicas pagando ao Bokka na conta Asaas do Wilson).
> **Fora de escopo:** Ponta 2 (subcontas Asaas / carnês e boletos emitidos pelas clínicas para pacientes), emissão de NFS-e automática e automação de WhatsApp.

---

## 1. Visão Geral e Premissas Fechadas

| Decisão | Definição | Origem |
|---|---|---|
| **Gateway** | Asaas API v3 (`https://api.asaas.com/v3` em produção; `https://api-sandbox.asaas.com/v3` em sandbox) | Conta própria do Wilson (CPF) já criada |
| **Checkout / PCI-DSS** | **Fatura hospedada do Asaas (`invoiceUrl`)** com `billingType = "UNDEFINED"` (cliente escolhe Cartão, Pix ou Boleto na página do Asaas). O Bokka **nunca** trafega nem armazena dados de cartão de crédito. | Menor risco, zero escopo PCI-DSS, recorrência automática no cartão quando cadastrado na fatura |
| **Trial grátis** | **7 dias corridos**, **sem cartão de crédito** e **sem CPF/CNPJ obrigatório no cadastro**, com **todos os módulos liberados**. Nada é criado no Asaas durante o trial. | `pesquisa-assinatura-direta-vs-trial`, `cadastro.html`, `planos.html` |
| **Carência (Grace Period)** | **5 dias corridos** após o vencimento (`PAYMENT_OVERDUE`) antes de suspender o acesso. | `plano-de-negocio-atlas-precos-asaas` (§5) |
| **Cancelamento** | Mantém acesso até o fim do período já pago (`acessoPagoAte`); não gera próximas cobranças. Dados não são apagados automaticamente. | FAQ em `planos.html` e `r36-cadastro.html` |
| **Clínicas internas / legadas** | Status `CORTESIA` (isenta de cobrança, nunca bloqueada) para contas internas (`bokka-dev`, `consultoriotainahsantos`) e migração segura das clínicas já existentes no Atlas. | Segurança de deploy em produção |
| **Quem gerencia a assinatura** | **Somente `PROPRIETARIO` ou `SOCIO`** (`user.temAcessoTotal()`), seguindo o mesmo padrão de segurança já adotado em usuários e inativação. | Padrão de autorização do Bokka |

---

## 2. Catálogo de Planos, Preços e Limites

Preços e capacidades fechados em `plano-de-negocio-atlas-precos-asaas`, `revisao-planos-start-pro-master-terminologia` e `docs/landing-esbocos/planos.html`.

> [!NOTE]
> Os valores abaixo são a **fonte de verdade no Backend** (`PlanoEnum`). O frontend **nunca** envia preço — envia apenas `{ plano, ciclo }` e o backend calcula o valor oficial.

| Plano (`PlanoEnum`) | Mensal (`MENSAL` / `MONTHLY`) | Anual à vista (`ANUAL` / `YEARLY`) | Equivalente mensal (anual) | Economia anual | Dentistas ativos | Usuários ativos (logins) | Módulos exclusivos |
|---|---:|---:|---:|---:|---:|---:|---|
| **`START`** | **R$ 69,90** | **R$ 718,80** | R$ 59,90/mês | R$ 120,00 | 1 | Até 2 | Agenda, Prontuário, Odontograma, Anamnese, Financeiro básico *(sem Estoque, sem Google Agenda)* |
| **`PRO`** | **R$ 119,90** | **R$ 1.198,80** | R$ 99,90/mês | R$ 240,00 *(2 meses grátis)* | Até 3 | Até 5 | Tudo do Start + **Estoque** + **Google Agenda** |
| **`MASTER`** | **R$ 199,90** | **R$ 2.038,80** | R$ 169,90/mês | R$ 360,00 | Ilimitados (`null`) | Ilimitados (`null`) | Tudo do Pro + módulos avançados futuros |

- **Plano Anual:** cobrança **única e à vista** no ciclo `YEARLY` (Pix, boleto ou cartão à vista — **sem parcelamento**), renovada a cada 12 meses até cancelamento.
- **Redes e Franquias:** tratado fora do autoatendimento (comercial / `CORTESIA` ou contrato customizado futuramente). Não entra no `PlanoEnum` de checkout agora.

---

## 3. Modelo de Trial e Ciclo de Vida da Assinatura

### 3.1. Por que NÃO criar cliente/assinatura no Asaas durante o Trial

1. No auto-cadastro (`POST /auth/register-clinica`), `cnpj` é opcional e não pedimos cartão — o Asaas exige `cpfCnpj` válido para gerar cobranças Pix/boleto.
2. Evita poluir a conta Asaas (especialmente em **CPF**, sujeita a análises de compliance) com leads curiosos que nunca assinam.
3. Mantém `POST /auth/register-clinica` 100% resiliente (zero dependência de rede externa no signup).

Ao cadastrar uma nova clínica em `POST /auth/register-clinica`:
- `Clinica.ativo = true`
- Cria documento `Assinatura` vinculado à clínica com:
  - `status = TRIAL`
  - `plano = null` *(ou `planoDesejado` opcional se vier da URL `?plano=pro`)*
  - `trialInicio = now`
  - `trialFim = now.plusDays(7)` *(fim do 7º dia, ex.: `LocalDate.now(ZONE_BR).plusDays(7)`)*

### 3.2. Máquina de Estados (`StatusAssinaturaEnum`)

```mermaid
stateDiagram-v2
    [*] --> TRIAL : POST /auth/register-clinica (7 dias)
    [*] --> CORTESIA : Clínicas internas / migração inicial

    TRIAL --> ATIVA : Pagamento confirmado (antes ou depois do 7º dia)
    TRIAL --> TRIAL_EXPIRADO : hoje > trialFim (sem pagamento)

    TRIAL_EXPIRADO --> ATIVA : Dono assina e pagamento é confirmado

    ATIVA --> INADIMPLENTE : Webhook PAYMENT_OVERDUE (inicia carência de 5 dias)
    ATIVA --> CANCELAMENTO_AGENDADO : Dono cancela (mantém acesso até acessoPagoAte)
    ATIVA --> SUSPENSA : Webhook PAYMENT_REFUNDED / CHARGEBACK da cobrança vigente

    INADIMPLENTE --> ATIVA : Webhook PAYMENT_CONFIRMED / PAYMENT_RECEIVED
    INADIMPLENTE --> SUSPENSA : hoje > atrasadoDesde + 5 dias
    INADIMPLENTE --> CANCELADA : Webhook SUBSCRIPTION_DELETED / INACTIVATED (sem saldo pago)

    SUSPENSA --> ATIVA : Pagamento regularizado ou nova assinatura paga

    CANCELAMENTO_AGENDADO --> CANCELADA : hoje > acessoPagoAte
    CANCELAMENTO_AGENDADO --> ATIVA : Dono reativa / nova assinatura paga

    CANCELADA --> ATIVA : Dono cria nova assinatura e paga
```

### 3.3. Regra de Acesso por Estado (Fonte Única da Verdade)

Para não depender exclusivamente de jobs agendados (que podem atrasar ou perder janelas em restart), o status efetivo é sempre derivado por `Assinatura.statusEfetivo(LocalDate hoje)` (fuso `America/Sao_Paulo`):

| Status armazenado | Condição temporal | Status efetivo | Acesso operacional | O que o usuário vê |
|---|---|---|---|---|
| `CORTESIA` | — | `CORTESIA` | **Liberado** | Normal (sem banner de cobrança) |
| `TRIAL` | `hoje <= trialFim` | `TRIAL` | **Liberado (tudo)** | Banner discreto: *"Teste grátis: faltam X dias"* + botão Assinar |
| `TRIAL` | `hoje > trialFim` | `TRIAL_EXPIRADO` | **Bloqueado (`402`)** | Dono: tela de escolha de plano/pagamento. Equipe: aviso de conta pausada |
| `ATIVA` | — | `ATIVA` | **Liberado** | Normal |
| `INADIMPLENTE` | `hoje <= atrasadoDesde.plusDays(5)` | `INADIMPLENTE` | **Liberado (carência)** | Banner de alerta para dono/sócio com link direto da fatura (`invoiceUrl`) |
| `INADIMPLENTE` | `hoje > atrasadoDesde.plusDays(5)` | `SUSPENSA` | **Bloqueado (`402`)** | Dono: tela de regularização com `invoiceUrl`. Equipe: aviso de conta pausada |
| `SUSPENSA` | — | `SUSPENSA` | **Bloqueado (`402`)** | Idem acima |
| `CANCELAMENTO_AGENDADO` | `hoje <= acessoPagoAte` | `CANCELAMENTO_AGENDADO` | **Liberado** | Banner informativo: *"Assinatura cancelada. Acesso disponível até DD/MM/AAAA"* |
| `CANCELAMENTO_AGENDADO` | `hoje > acessoPagoAte` | `CANCELADA` | **Bloqueado (`402`)** | Dono: tela para reativar/assinar novo plano. Equipe: aviso de conta pausada |
| `CANCELADA` | — | `CANCELADA` | **Bloqueado (`402`)** | Idem acima |

> [!TIP]
> Um `@Scheduled` diário leve (ex.: 03:00 `America/Sao_Paulo`) pode materializar transições expiradas (`TRIAL -> TRIAL_EXPIRADO`, `INADIMPLENTE -> SUSPENSA`, `CANCELAMENTO_AGENDADO -> CANCELADA`) no MongoDB para relatórios e disparo de e-mails de aviso — mas o bloqueio real funciona **em tempo real** via `statusEfetivo()` mesmo antes do job rodar.

---

## 4. Integração com o Modelo Atual (MongoDB, Auth e Filtros)

### 4.1. Por que NÃO usar `Clinica.ativo = false` para inadimplência

Hoje, `LoginService.java` (linhas 82, 116, 176) e `SecurityFilter.java` (linha 53) bloqueiam **qualquer** login e **qualquer** requisição se `Clinica.ativo != true`, retornando `401`/`403` sem corpo — o que faz `odonto-clinic-web/src/lib/api.ts:66-76` deslogar o usuário automaticamente.

Se a inadimplência setasse `Clinica.ativo = false`, o proprietário **ficaria trancado do lado de fora e não conseguiria nem logar para pagar a fatura**.

Portanto:
- **`Clinica.ativo`** continua sendo o **kill-switch administrativo / soft-delete**.
- **Bloqueio por assinatura** acontece em um filtro dedicado (**`AssinaturaFilter`**), registrado no `SecurityConfig` **depois** do `SecurityFilter`.

### 4.2. Comportamento do `AssinaturaFilter`

1. Se o `SecurityContext` não estiver autenticado (rotas públicas), deixa passar (`chain.doFilter`).
2. Se a URI estiver na **whitelist de regularização/sessão**, deixa passar:
   - `/auth/**` (login, perfil, confirmar e-mail, etc.)
   - `/api/usuarios/me` e `/api/usuarios/me/preferences` (necessário para o app montar sessão, role e tema)
   - `/api/assinatura/**` (ver status, faturas, assinar, cancelar, trocar plano)
   - `/api/public/webhooks/**`
   - `/error`, `/swagger-ui/**`, `/v3/api-docs/**`
3. Para todas as demais rotas (`/api/**`):
   - Busca a `Assinatura` da `clinicaId` do usuário autenticado (com cache curto em memória ou leitura direta por índice único em `clinicaId` — 1 query indexada leve).
   - Se a clínica **não tiver** documento `Assinatura` (legado antes da migração): trata como `CORTESIA` (ou cria `CORTESIA` na migração) — **nunca** derruba clínica legada de surpresa.
   - Se `assinatura.bloqueiaAcesso(hoje)` for `true` (`TRIAL_EXPIRADO`, `SUSPENSA` ou `CANCELADA`):
     - Interrompe a requisição retornando **`HTTP 402 Payment Required`** no formato `ErroPadrao` (via `HandlerExceptionResolver`, igual ao `accessDeniedHandler` em `SecurityConfig.java:110`!) com mensagem clara conforme o motivo:
       - `TRIAL_EXPIRADO`: `"Seu período de teste terminou. Escolha um plano para continuar usando o Bokka."`
       - `SUSPENSA`: `"O acesso da clínica está suspenso por pendência financeira. Regularize a fatura para voltar a usar o sistema."`
       - `CANCELADA`: `"A assinatura desta clínica está cancelada. Assine um plano para reativar o acesso."`
     - **Por que `402` é perfeito para o frontend atual?** Em `odonto-clinic-web/src/lib/api.ts:66-68`, `402` **não** dispara logout automático (apenas `401` e `403` sem mensagem disparam), e o frontend pode interceptar `402` de forma limpa para redirecionar para `/assinatura`!

### 4.3. Collections no MongoDB

Manter a modelagem enxuta (3 collections novas, todas isoladas por `clinicaId`, zero impacto nas collections existentes; em `Clinica.java` não precisa nem duplicar campos mutáveis que podem dessincronizar):

#### 1) `assinaturas` (`Assinatura.java`) — 1 documento por clínica

| Campo | Tipo | Índice / Regra | Descrição |
|---|---|---|---|
| `id` | `String` | `@Id` | ID interno |
| `clinicaId` | `String` | **`@Indexed(unique = true)`** | Tenant dono da assinatura |
| `status` | `StatusAssinaturaEnum` | Obrigatório | `CORTESIA`, `TRIAL`, `TRIAL_EXPIRADO`, `ATIVA`, `INADIMPLENTE`, `SUSPENSA`, `CANCELAMENTO_AGENDADO`, `CANCELADA` |
| `plano` | `PlanoEnum` | Nullable no trial | `START`, `PRO`, `MASTER` |
| `ciclo` | `CicloAssinaturaEnum` | Nullable no trial | `MENSAL`, `ANUAL` |
| `trialInicio` | `LocalDate` | — | Data de início do trial |
| `trialFim` | `LocalDate` | — | `trialInicio + 7 dias` |
| `acessoPagoAte` | `LocalDate` | — | Última data coberta por pagamento confirmado (usado no cancelamento agendado) |
| `atrasadoDesde` | `LocalDate` | — | `dueDate` da cobrança vencida que disparou `INADIMPLENTE` (base dos 5 dias de carência) |
| `cancelamentoAgendadoEm` | `LocalDateTime` | — | Quando o dono pediu cancelamento |
| `asaasCustomerId` | `String` | `@Indexed` | ID `cus_...` no Asaas (reaproveitado em novas assinaturas da mesma clínica) |
| `asaasSubscriptionId` | `String` | `@Indexed` | ID `sub_...` da assinatura ativa/pendente atual no Asaas |
| `ultimoAsaasPaymentId` | `String` | — | ID `pay_...` da cobrança vigente (para checagem de estorno/atraso) |
| `ultimaInvoiceUrl` | `String` | — | Link da fatura hospedada da cobrança pendente/vencida atual |
| `proximoVencimento` | `LocalDate` | — | `nextDueDate` retornado pelo Asaas |
| `billingTypeAtual` | `String` | — | Último meio usado (`PIX`, `BOLETO`, `CREDIT_CARD`, `UNDEFINED`) |
| `dadosFaturamento` | subdocumento | — | `{ nome, cpfCnpj, email, telefone }` usados no customer Asaas |
| `assinaturaPendenteTroca` | subdocumento | Nullable | Se o dono iniciou um checkout novo enquanto está em `TRIAL`, `SUSPENSA` ou `CANCELADA`, guarda `{ asaasSubscriptionId, plano, ciclo, asaasPaymentId, invoiceUrl, criadaEm }` para evitar duplicação em clique duplo e só promover o plano no webhook de confirmação |
| `createdAt` / `updatedAt` | `LocalDateTime` | — | Auditoria |

#### 2) `asaas_cobrancas` (`AsaasCobranca.java`) — Histórico local de faturas da clínica

| Campo | Tipo | Índice / Regra | Descrição |
|---|---|---|---|
| `id` | `String` | `@Id` | ID interno |
| `clinicaId` | `String` | `@Indexed` | Tenant (toda query do usuário filtra por `clinicaId`!) |
| `asaasPaymentId` | `String` | **`@Indexed(unique = true)`** | ID `pay_...` do Asaas |
| `asaasSubscriptionId` | `String` | `@Indexed` | ID `sub_...` vinculada |
| `plano` | `PlanoEnum` | — | Snapshot do plano naquela fatura |
| `ciclo` | `CicloAssinaturaEnum` | — | Snapshot do ciclo naquela fatura |
| `valor` | `BigDecimal` | — | Valor cobrado |
| `status` | `String` | — | `PENDING`, `CONFIRMED`, `RECEIVED`, `OVERDUE`, `REFUNDED`, `DELETED`, `CHARGEBACK_REQUESTED`, etc. |
| `billingType` | `String` | — | `PIX`, `BOLETO`, `CREDIT_CARD`, `UNDEFINED` |
| `dueDate` | `LocalDate` | — | Vencimento da fatura |
| `paidAt` | `LocalDateTime` | — | Data/hora da confirmação |
| `invoiceUrl` | `String` | — | Link da fatura hospedada |
| `createdAt` / `updatedAt` | `LocalDateTime` | — | Auditoria |

> **Por que manter `asaas_cobrancas`?**
> 1. Permite a tela de Assinatura listar o histórico de faturas sem chamar o Asaas a cada `GET`.
> 2. Permite **proteção contra webhooks fora de ordem** (ex.: ignorar um `PAYMENT_OVERDUE` antigo se aquela cobrança já está `CONFIRMED`/`RECEIVED`).

#### 3) `asaas_webhook_eventos` (`AsaasWebhookEvento.java`) — Idempotência e Auditoria

| Campo | Tipo | Índice / Regra | Descrição |
|---|---|---|---|
| `id` | `String` | `@Id` | ID interno |
| `eventId` | `String` | **`@Indexed(unique = true)`** | Campo `id` raiz enviado pelo Asaas (ex.: `evt_05b708...&368604920`) |
| `eventType` | `String` | — | Ex.: `PAYMENT_RECEIVED`, `PAYMENT_OVERDUE`, `SUBSCRIPTION_INACTIVATED` |
| `asaasPaymentId` | `String` | `@Indexed` | `payment.id` (se evento de cobrança) |
| `asaasSubscriptionId` | `String` | `@Indexed` | `payment.subscription` ou `subscription.id` |
| `clinicaId` | `String` | `@Indexed` | Clínica resolvida (pode ser `null` se evento ignorado/órfão) |
| `resultado` | `String` | — | `PROCESSADO`, `IGNORADO_EVENTO_NAO_TRATADO`, `IGNORADO_FORA_DE_ORDEM`, `IGNORADO_ASSINATURA_DESCONHECIDA`, `ERRO` |
| `erroDetalhe` | `String` | — | Somente mensagem curta se falhar |
| `recebidoEm` | `LocalDateTime` | — | Timestamp de recebimento |

---

## 5. Fluxo Técnico Completo com a API v3 do Asaas

### 5.1. Configuração e Autenticação de Saída

Usar **`RestClient`** nativo do Spring Boot 4.0.6 (`spring-boot-starter-webmvc`, **sem adicionar dependências no `pom.xml`**), com timeout curto (connect 5s, read 15s).

**Propriedades em `application.properties` (mesmo padrão do Resend / Google Calendar):**

```properties
# ============ ASSINATURA / ASAAS (Ponta 1) ============
# Vazio = integração desativada (testes e dev local sobem sem rede)
asaas.api-key=${ASAAS_API_KEY:}
# Sandbox: https://api-sandbox.asaas.com/v3 | Produção: https://api.asaas.com/v3
asaas.base-url=${ASAAS_BASE_URL:https://api-sandbox.asaas.com/v3}
# Segredo exclusivo do webhook (32-255 chars). NUNCA usar a ASAAS_API_KEY aqui!
asaas.webhook-token=${ASAAS_WEBHOOK_TOKEN:}
# Obrigatório em contas novas do Asaas
asaas.user-agent=${ASAAS_USER_AGENT:Bokka/1.0}
```

**Headers obrigatórios em TODA requisição de saída para o Asaas:**
```http
access_token: ${asaas.api-key}
User-Agent: Bokka/1.0
Content-Type: application/json
Accept: application/json
```

> [!CAUTION]
> **Nunca logar `access_token`, `asaas-access-token` nem payloads completos contendo CPF/CNPJ em nível INFO/WARN.** Mascarar CPF/CNPJ nos logs se necessário.

### 5.2. Fluxo de Contratação (`Criar Cliente -> Criar Assinatura -> Obter Fatura`)

```mermaid
sequenceDiagram
    actor Dono as Proprietário/Sócio (Frontend)
    participant API as Bokka Backend
    participant DB as MongoDB
    participant Asaas as Asaas API v3

    Dono->>API: POST /api/assinatura/assinar {plano, ciclo, nome, cpfCnpj, email, telefone}
    API->>API: Valida role (PROPRIETARIO/SOCIO) + CPF/CNPJ + plano/ciclo
    API->>DB: Busca Assinatura da clinicaId

    alt Já existe checkout pendente igual (idempotência de clique duplo)
        API-->>Dono: 200 OK {invoiceUrl, plano, ciclo, valor}
    else Novo checkout
        alt asaasCustomerId == null
            API->>Asaas: POST /v3/customers {name, cpfCnpj, email, mobilePhone, externalReference: clinicaId}
            Asaas-->>API: 200 {id: "cus_..."}
            API->>DB: Salva asaasCustomerId + dadosFaturamento
        else asaasCustomerId != null (atualiza se dados mudaram)
            API->>Asaas: PUT /v3/customers/{cus_id} {name, cpfCnpj, email, mobilePhone}
        end

        API->>Asaas: POST /v3/subscriptions {customer, billingType: "UNDEFINED", value, nextDueDate, cycle, description, externalReference}
        Asaas-->>API: 200 {id: "sub_..."}

        API->>Asaas: GET /v3/subscriptions/{sub_id}/payments?limit=1
        Asaas-->>API: 200 {data: [{id: "pay_...", invoiceUrl: "https://www.asaas.com/i/...", dueDate, status}]}

        API->>DB: Registra assinaturaPendenteTroca + salva AsaasCobranca (PENDING)
        API-->>Dono: 201 Created {subscriptionId, paymentId, invoiceUrl, valor, vencimento}
    end

    Dono->>Asaas: Abre invoiceUrl e paga via Pix, Cartão ou Boleto
    Asaas->>API: POST /api/public/webhooks/asaas (PAYMENT_CONFIRMED / PAYMENT_RECEIVED)
    API->>DB: Grava evento (idempotente) + ativa Assinatura (status = ATIVA, acessoPagoAte)
    API-->>Asaas: 200 OK
```

### 5.3. Detalhes Críticos das Chamadas ao Asaas

1. **`POST /v3/customers`**
   - `name`: nome/razão social informado no faturamento
   - `cpfCnpj`: somente dígitos (11 ou 14), validado antes com dígito verificador
   - `email`: e-mail de faturamento
   - `mobilePhone`: somente dígitos (10 ou 11), opcional
   - `externalReference`: `clinica.getId()`
   - `notificationDisabled`: `false` *(deixar o Asaas enviar lembretes de vencimento por e-mail/SMS — reduz inadimplência sem custo extra de e-mail para o Bokka!)*

2. **`POST /v3/subscriptions`**
   - `customer`: `asaasCustomerId`
   - `billingType`: `"UNDEFINED"` *(cliente escolhe Pix, Cartão ou Boleto na `invoiceUrl`; ao escolher Cartão, o Asaas tokeniza e cobra automaticamente nos próximos meses!)*
   - `value`: valor oficial de `PlanoEnum` (`69.90` / `718.80`, `119.90` / `1198.80`, `199.90` / `2038.80`)
   - `cycle`: `"MONTHLY"` ou `"YEARLY"`
   - `nextDueDate`: **`LocalDate.now(ZONE_BR)` (hoje)** quando o dono clica em "Assinar agora" *(gera a cobrança imediatamente para o cliente pagar na `invoiceUrl`; a assinatura no Bokka só passa a `ATIVA` quando o webhook de confirmação chegar)*.
     - **Atenção se estiver no meio do Trial:** se o cliente ainda tem dias de trial sobrando (ex.: dia 3 de 7) e já decide assinar agora, **ou** cobra hoje (`nextDueDate = hoje`, ativando o ciclo de 30/365 dias a partir de hoje) **ou** usa `acessoPagoAte = max(hoje, trialFim) + periodo` para não desperdiçar os dias grátis restantes! **Recomendação:** cobrar hoje (`nextDueDate = hoje`) e somar os dias restantes do trial no `acessoPagoAte` local apenas como bonificação, mantendo simples.
   - `description`: `"Bokka — Plano Pro (Mensal)"` (limpo, sem jargão)
   - `externalReference`: `"clinica:" + clinicaId + ":" + plano.name() + ":" + ciclo.name()`

3. **`GET /v3/subscriptions/{id}/payments?limit=1`**
   - Obrigatório porque `POST /v3/subscriptions` **não** devolve `invoiceUrl`.
   - Extrair do primeiro elemento de `data[]`: `id` (`pay_...`), `invoiceUrl`, `dueDate`, `status`, `value`.

4. **Troca de Plano (Upgrade / Downgrade) e Troca de Ciclo (Mensal ↔ Anual):**
   - **Caso 1 — Mudança dentro do mesmo ciclo** (ex.: `START Mensal -> PRO Mensal`):
     - Pode usar `PUT /v3/subscriptions/{id}` com `{ value: novoValor, description: novaDescricao, externalReference: novoRef, updatePendingPayments: true }` — **ou**, ainda mais simples e livre de bugs de pro-rata no MVP:
   - **Recomendação para o MVP (simples e 100% previsível):**
     - **Upgrade imediato / troca de ciclo:** cria nova assinatura no Asaas com `nextDueDate = hoje` (como `assinaturaPendenteTroca`). **Somente quando o webhook `PAYMENT_CONFIRMED`/`PAYMENT_RECEIVED` da nova assinatura chegar**, o Bokka ativa o novo plano e chama `DELETE /v3/subscriptions/{asaasSubscriptionIdAntiga}` para cancelar a assinatura anterior! Se o dono desistir e fechar a `invoiceUrl`, a assinatura antiga continua intacta e o cliente não perde o acesso!
     - **Cancelamento pelo dono (`POST /api/assinatura/cancelar`):** chama `DELETE /v3/subscriptions/{asaasSubscriptionId}` no Asaas. No banco, se `acessoPagoAte != null && !hoje.isAfter(acessoPagoAte)`, seta `status = CANCELAMENTO_AGENDADO` e `cancelamentoAgendadoEm = now`; senão, seta `status = CANCELADA`.

---

## 6. Webhooks do Asaas — Eventos, Segurança e Idempotência

### 6.1. Endpoint e Segurança

- **Rota:** `POST /api/public/webhooks/asaas`
- **Exposição em `SecurityConfig.java`:** `.requestMatchers(HttpMethod.POST, "/api/public/webhooks/asaas").permitAll()` (igual a `/api/public/webhooks/google-calendar`).
- **Autenticação obrigatória:**
  1. Ler header **`asaas-access-token`**.
  2. Se `asaas.webhook-token` configurado no servidor estiver vazio → retornar `503 Service Unavailable` (nunca aceitar webhook sem segredo configurado!).
  3. Comparar com `MessageDigest.isEqual(esperadoBytes, recebidoBytes)` (tempo constante, evita timing attack). Se não bater → retornar **`401 Unauthorized`** (ou `403`).
- **Rate limit:** aplicar `RateLimitService` por IP (ex.: 300 req/min) apenas como defesa contra flood, sem atrapalhar rajadas legítimas do Asaas no dia de vencimento.
- **Resposta HTTP:** **SEMPRE retornar `HTTP 200 OK`** (`ResponseEntity.ok(Map.of("ok", true))`) em menos de **10 segundos** (o Asaas trata `201`/`204`/`4xx`/`5xx` como falha e pausa a fila após 15 falhas consecutivas!).
  - **Eventos desconhecidos, duplicados ou de cobranças que não pertencem a nenhuma assinatura do Bokka:** registrar (ou ignorar) e retornar **`200 OK`** para não travar a fila do Asaas!
  - **Só retornar `500`** em falha real transitória de infraestrutura (ex.: MongoDB fora do ar), para que o Asaas tente novamente no backoff progressivo (30s, 1m, 3m30, 5m...).

### 6.2. Quais Webhooks Configurar no Painel do Asaas e Como Tratar Cada Um

Configurar no painel Asaas (*Integrações > Webhooks*, API v3, tipo de envio Sequencial ou Não Sequencial — nossa idempotência suporta **ambos**, inclusive entregas fora de ordem):

| Evento do Asaas | Significado | Ação no Bokka | Transição de `Assinatura` |
|---|---|---|---|
| **`PAYMENT_CREATED`** | Nova cobrança periódica gerada para o próximo ciclo | Upsert em `asaas_cobrancas` (`PENDING`), atualiza `ultimaInvoiceUrl` e `proximoVencimento` se for da assinatura ativa | Sem mudança de status (mantém `ATIVA`) |
| **`PAYMENT_CONFIRMED`** | Pagamento confirmado (ex.: Cartão aprovado antes do repasse D+30) | Upsert `asaas_cobrancas` (`CONFIRMED`, `paidAt = now`). Se for de `assinaturaPendenteTroca`, promove para assinatura oficial e dispara cancelamento da assinatura anterior no Asaas (assíncrono!). Atualiza `acessoPagoAte = calcFimCiclo(dueDate, ciclo)`, limpa `atrasadoDesde` e `cancelamentoAgendadoEm`. | **`ATIVA`** |
| **`PAYMENT_RECEIVED`** | Dinheiro liquidado (Pix, Boleto ou repasse de Cartão) | Mesma regra de ativação de `PAYMENT_CONFIRMED` (idempotente: se `PAYMENT_CONFIRMED` já ativou esta cobrança, apenas atualiza `asaas_cobrancas.status = RECEIVED` sem estender `acessoPagoAte` duas vezes!) | **`ATIVA`** |
| **`PAYMENT_OVERDUE`** | Cobrança passou do vencimento sem pagamento | Upsert `asaas_cobrancas` (`OVERDUE`). **Guarda fora-de-ordem:** só aplica se esta cobrança **não** estiver já `CONFIRMED`/`RECEIVED` e se pertencer à assinatura ativa atual. Se `status == ATIVA`, muda para `INADIMPLENTE` com `atrasadoDesde = payment.dueDate` e atualiza `ultimaInvoiceUrl`. | **`INADIMPLENTE`** *(carência de 5 dias; vira `SUSPENSA` após D+5)* |
| **`PAYMENT_REFUNDED`** | Cobrança estornada totalmente | Upsert `asaas_cobrancas` (`REFUNDED`). Se `payment.id` for `ultimoAsaasPaymentId` (a cobrança que sustenta o período atual): revoga acesso imediatamente (`acessoPagoAte = ontem`). | **`SUSPENSA`** |
| **`PAYMENT_CHARGEBACK_REQUESTED`** | Contestação no cartão (chargeback) | Upsert `asaas_cobrancas` (`CHARGEBACK_REQUESTED`). Se for a cobrança vigente: revoga acesso imediatamente + log `WARN` para o Wilson investigar. | **`SUSPENSA`** |
| **`PAYMENT_DELETED`** | Cobrança pendente removida no Asaas | Atualiza `asaas_cobrancas` (`DELETED`). **Não** cancela nem suspende clínica se a cobrança já não for a única vigente (muito comum ao cancelar/trocar assinatura). | Sem mudança automática |
| **`SUBSCRIPTION_INACTIVATED`** | Assinatura inativada no Asaas | Se `subscription.id` for a `asaasSubscriptionId` ativa atual: se `acessoPagoAte >= hoje`, marca `CANCELAMENTO_AGENDADO`; senão, `CANCELADA`. *(Se for de uma assinatura antiga já substituída, ignorar!)* | `CANCELAMENTO_AGENDADO` ou `CANCELADA` |
| **`SUBSCRIPTION_DELETED`** | Assinatura excluída no Asaas | Mesma regra de `SUBSCRIPTION_INACTIVATED` (só afeta se for a `asaasSubscriptionId` atual). | `CANCELAMENTO_AGENDADO` ou `CANCELADA` |

### 6.3. Algoritmo Exato de Idempotência (Passo a Passo)

```text
1. Validar header asaas-access-token em tempo constante. Inválido -> 401.
2. Parsear payload mínimo: { id (eventId), event, payment?, subscription? }.
   - Se eventId ausente -> 400.
3. Tentar gravar AsaasWebhookEvento(eventId, ...) na collection com índice UNIQUE em eventId.
   - Se lançar DuplicateKeyException -> JÁ FOI PROCESSADO -> retornar 200 OK imediatamente!
4. Resolver a Assinatura no MongoDB:
   - Buscar por asaasSubscriptionId (de payment.subscription ou subscription.id),
     OU em assinaturaPendenteTroca.asaasSubscriptionId,
     OU fallback por asaasCustomerId (payment.customer).
   - Se não encontrar -> marcar evento como IGNORADO_ASSINATURA_DESCONHECIDA -> retornar 200 OK.
5. Aplicar guarda de ordem na cobrança (se evento PAYMENT_*):
   - Buscar AsaasCobranca por asaasPaymentId.
   - Se evento == PAYMENT_OVERDUE e cobrança já está CONFIRMED ou RECEIVED ->
     marcar evento como IGNORADO_FORA_DE_ORDEM -> retornar 200 OK.
   - Se evento == PAYMENT_RECEIVED e cobrança já está CONFIRMED ->
     apenas atualizar status da cobrança para RECEIVED (não recalcular acessoPagoAte de novo!).
6. Atualizar Assinatura e AsaasCobranca atomicamente; atualizar evento para PROCESSADO.
7. Se houve promoção de assinaturaPendenteTroca com assinatura anterior no Asaas:
   - Cancelar a assinatura antiga no Asaas de forma ASSÍNCRONA (fora da thread HTTP do webhook,
     usando Executor dedicado, igual ao GoogleCalendarAsyncConfig) para garantir resposta < 1s!
8. Retornar 200 OK.
```

> [!WARNING]
> **Cálculo de `acessoPagoAte` (não somar duas vezes!):**
> Nunca fazer `acessoPagoAte = acessoPagoAte.plusMonths(1)` (pois reentrega ou `CONFIRMED` + `RECEIVED` dobraria o prazo!).
> Calcular sempre de forma **determinística a partir da data da cobrança**:
> - Base: `base = max(dueDate, dataPagamento)` (ou `dueDate` se pago antes do vencimento, para manter o dia âncora).
> - `MENSAL`: `novoFim = base.plusMonths(1)`
> - `ANUAL`: `novoFim = base.plusYears(1)`
> - Aplicar `assinatura.acessoPagoAte = max(assinatura.acessoPagoAte, novoFim)`.
> Assim, processar `PAYMENT_CONFIRMED` e depois `PAYMENT_RECEIVED` para o mesmo `payment.id` produz **exatamente a mesma data**!

---

## 7. Contrato de API do Bokka (`/api/assinatura`)

Todos os endpoints abaixo exigem JWT válido e estão na **whitelist do `AssinaturaFilter`** (funcionam mesmo com a clínica suspensa ou trial expirado!).

| Método e Rota | Quem acessa | Finalidade |
|---|---|---|
| `GET /api/assinatura` | **Qualquer usuário logado da clínica** | Retorna resumo da assinatura da clínica atual (`statusEfetivo`, `plano`, `ciclo`, `trialFim`, `acessoPagoAte`, `diasRestantesTrial`, `diasRestantesCarencia`, `proximoVencimento`, `ultimaInvoiceUrl` *(só se dono/sócio)*, `podeGerenciar` = `user.temAcessoTotal()`). |
| `GET /api/assinatura/planos` | Qualquer usuário logado | Catálogo oficial dos 3 planos (`START`, `PRO`, `MASTER`) com preços mensais/anuais e limites (fonte única da verdade para o frontend). |
| `GET /api/assinatura/faturas` | **Somente `PROPRIETARIO` / `SOCIO`** (`403` para outros) | Lista `asaas_cobrancas` da clínica ordenadas por `dueDate desc` (com `invoiceUrl`, `valor`, `status`, `billingType`). |
| `POST /api/assinatura/assinar` | **Somente `PROPRIETARIO` / `SOCIO`** (`403` para outros) | Cria/atualiza customer no Asaas, cria assinatura (`MONTHLY` ou `YEARLY`, `billingType = UNDEFINED`) e devolve `{ subscriptionId, paymentId, invoiceUrl, valor, vencimento }`. |
| `POST /api/assinatura/cancelar` | **Somente `PROPRIETARIO` / `SOCIO`** (`403` para outros) | Cancela a assinatura ativa no Asaas (`DELETE /v3/subscriptions/{id}`) e agenda encerramento para `acessoPagoAte`. |
| `POST /api/public/webhooks/asaas` | **Asaas** (`asaas-access-token`) | Recebe eventos de pagamento e assinatura. Sempre `200 OK` após autenticação e gravação. |

### Exemplo de payload `POST /api/assinatura/assinar`

```json
{
  "plano": "PRO",
  "ciclo": "MENSAL",
  "nome": "Clínica Sorriso Ltda",
  "cpfCnpj": "12345678000190",
  "email": "financeiro@clinicasorriso.com.br",
  "telefone": "11987654321"
}
```

### Exemplo de resposta `GET /api/assinatura`

```json
{
  "status": "TRIAL",
  "bloqueada": false,
  "plano": null,
  "ciclo": null,
  "trialFim": "2026-12-09",
  "diasRestantesTrial": 5,
  "acessoPagoAte": null,
  "atrasadoDesde": null,
  "diasRestantesCarencia": null,
  "proximoVencimento": null,
  "ultimaInvoiceUrl": null,
  "podeGerenciar": true
}
```

---

## 8. Limites por Plano (Feature Gating — Faseamento Recomendado)

Para entregar valor rápido sem misturar complexidade desnecessária no primeiro PR:

### Etapa 1 — Core Billing (Implementar AGORA)
- Modelagem (`Assinatura`, `AsaasCobranca`, `AsaasWebhookEvento`, enums `PlanoEnum`, `CicloAssinaturaEnum`, `StatusAssinaturaEnum`).
- `AsaasClient` (`RestClient` + `access_token` + `User-Agent`, desabilitado com segurança quando `asaas.api-key` estiver vazia).
- `AssinaturaService` + `AssinaturaController` (`/api/assinatura/**`).
- `AsaasWebhookController` + `AsaasWebhookService` (`/api/public/webhooks/asaas`) com idempotência dupla.
- `AssinaturaFilter` bloqueando rotas operacionais com `HTTP 402` quando `TRIAL_EXPIRADO`, `SUSPENSA` ou `CANCELADA`.
- Ajuste em `AuthController.registerClinica` para criar `Assinatura` em `TRIAL` (7 dias).
- Script/seed de migração idempotente marcando clínicas existentes sem assinatura como `CORTESIA` (ou `AssinaturaService` tratando ausência como `CORTESIA` até o Wilson definir o plano de cada clínica piloto).

### Etapa 2 — Travas de Capacidade e Módulos por Plano (Logo após homologar o Sandbox)
Quando a cobrança estiver homologada de ponta a ponta, ativar `PlanoLimiteService` nas criações/rotas:
- **Durante `TRIAL` e `CORTESIA`:** sem limites (tudo liberado).
- **`START`:**
  - `POST /api/dentistas` (e reativar): bloqueia se `countByClinicaIdAndAtivoTrue >= 1` (`403` com mensagem sugerindo upgrade para o Pro).
  - `POST /api/usuarios` (e reativar): bloqueia se `countByClinicaIdAndAtivoTrue >= 2`.
  - `/api/estoque/**` e `/api/google-calendar/**`: `403` com mensagem indicando que o recurso faz parte do plano Pro.
- **`PRO`:**
  - Dentistas ativos `<= 3`; Usuários ativos `<= 5`. Estoque e Google Agenda liberados.
- **`MASTER`:**
  - Sem limite de dentistas nem usuários; todos os módulos liberados.
- **Regra para downgrade:** se a clínica está no Pro com 3 dentistas e tenta baixar para o Start, `POST /api/assinatura/assinar` valida antes e responde `400` explicando: *"O plano Start permite até 1 dentista ativo e 2 usuários ativos. Inative os cadastros excedentes antes de mudar de plano."*

---

## 9. Observações Operacionais: Conta Pessoa Física (CPF) no Asaas

Como a conta do Wilson foi criada inicialmente em **CPF**:

1. **Limites técnicos atendem com folga o lançamento:** cobranças de R$ 5,00 a R$ 50.000,00 (nossos planos vão de R$ 69,90 a R$ 2.038,80), até 100 cobranças/dia em análise e 2.000/dia após aprovação.
2. **Atenção a compliance/volume:** contas PF recebendo recorrência comercial contínua podem sofrer pedidos de comprovação ou recomendação do Asaas para migrar para CNPJ conforme a base de clientes crescer.
3. **Arquitetura pronta para migração para CNPJ sem mudar código:**
   - Todos os segredos ficam em variáveis de ambiente (`ASAAS_API_KEY`, `ASAAS_WEBHOOK_TOKEN`, `ASAAS_BASE_URL`).
   - Se o Wilson migrar a conta existente para CNPJ dentro do próprio Asaas, os `cus_...` e `sub_...` continuam os mesmos. Se abrir uma nova conta PJ separada, basta trocar as env vars e resetar os `asaasCustomerId`/`asaasSubscriptionId` das clínicas.
4. **Checklist antes de ir para produção (VPS):**
   - Testar fluxo completo primeiro com `ASAAS_BASE_URL=https://api-sandbox.asaas.com/v3` e API Key do Sandbox (o Sandbox do Asaas permite simular pagamento de boleto/Pix/cartão em 1 clique!).
   - Configurar o webhook no painel Asaas apontando para `https://api.bokka.com.br/api/public/webhooks/asaas` com um token aleatório forte (`openssl rand -hex 32`), diferente da API Key.
   - Garantir que `consultoriotainahsantos` e `bokka-dev` fiquem com `status = CORTESIA` antes de ativar o `AssinaturaFilter` em produção.

---

## 10. Checklist de Testes Obrigatórios para o Backend

1. **Cadastro + Trial:** `POST /auth/register-clinica` cria `Assinatura` com `TRIAL` e `trialFim = hoje + 7`; clínica acessa rotas normalmente durante os 7 dias e recebe `402` no 8º dia (exceto `/auth/**`, `/api/usuarios/me`, `/api/assinatura/**`).
2. **Autorização:** `ADMINISTRADOR`, `DENTISTA` e `RECEPCIONISTA` recebem `403` em `POST /api/assinatura/assinar`, `POST /api/assinatura/cancelar` e `GET /api/assinatura/faturas`; conseguem ler `GET /api/assinatura` (com `podeGerenciar = false` e sem `ultimaInvoiceUrl`).
3. **Validação de preço e CPF/CNPJ:** backend ignora qualquer tentativa de preço externo, valida CPF/CNPJ com dígito verificador e isola todas as queries por `clinicaId` (multitenancy).
4. **Fluxo Asaas (mockando `AsaasClient`):** criar customer (1ª vez) → reaproveitar customer (2ª vez) → criar subscription (`MONTHLY` e `YEARLY`, `billingType = UNDEFINED`) → buscar `invoiceUrl` em `GET /subscriptions/{id}/payments` → idempotência de clique duplo.
5. **Webhooks — segurança:** sem header `asaas-access-token` (`401`), token errado (`401`), token servidor vazio (`503`).
6. **Webhooks — ciclo de vida e idempotência:**
   - Mesmo `eventId` enviado 2x → segunda chamada retorna `200 OK` sem alterar nada.
   - `PAYMENT_CONFIRMED` seguido de `PAYMENT_RECEIVED` na mesma cobrança → ambos `200 OK`, `acessoPagoAte` **não** soma dois meses.
   - `PAYMENT_OVERDUE` chegando **depois** de `PAYMENT_RECEIVED` da mesma cobrança → ignorado (`200 OK`), clínica permanece `ATIVA`.
   - `PAYMENT_OVERDUE` → `INADIMPLENTE` (acesso liberado do dia 1 ao dia 5; `402` a partir do dia 6) → `PAYMENT_RECEIVED` restaura `ATIVA` imediatamente.
   - `PAYMENT_REFUNDED` e `PAYMENT_CHARGEBACK_REQUESTED` da cobrança vigente → `SUSPENSA` (`402` imediato).
   - `POST /api/assinatura/cancelar` + `SUBSCRIPTION_DELETED` → mantém acesso até `acessoPagoAte`, bloqueia com `402` no dia seguinte.
   - Evento de cobrança/assinatura desconhecida → retorna `200 OK` (não trava a fila do Asaas).
7. **Retrocompatibilidade:** clínica legada sem documento `Assinatura` (ou com `CORTESIA`) continua funcionando normalmente sem `402`.
