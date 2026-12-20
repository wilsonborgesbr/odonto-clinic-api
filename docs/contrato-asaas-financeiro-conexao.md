# Contrato: conectar a conta Asaas da clínica (cobrança de pacientes)

Incremento 1 da integração Asaas Financeiro: só a conexão. Cobrança e nota fiscal vêm nos próximos incrementos.
Não tem nada a ver com a assinatura do Bokka (`/api/assinatura`): outra chave, outro webhook, outra coleção.

## Regras comuns às 3 rotas

- Autenticação: JWT normal. Só **proprietário** ou **sócio** (pelo cargo; a permissão `CONFIGURACOES` sozinha não basta).
- Plano: **conectar** exige Pro ou Master. **Status** e **desconectar** ficam liberados no Start, para quem rebaixou
  conseguir ver e apagar a chave. Teste grátis e cortesia não têm trava (igual ao resto do sistema).
- A chave **nunca volta** em resposta nenhuma: só os 4 últimos caracteres (`apiKeyUltimos4`).
- O ambiente (`PRODUCAO`/`SANDBOX`) é do servidor; a tela não escolhe.

## Resposta das 3 rotas (200)

```json
{
  "conectado": true,
  "ambiente": "PRODUCAO",
  "apiKeyUltimos4": "c2Fh",
  "contaNome": "Clínica Sorriso Ltda",
  "contaStatusKyc": "APPROVED",
  "municipioIntegrado": true,
  "syncStatus": "ATIVO",
  "conectadoEm": "2026-12-08T09:15:00",
  "desconectadoEm": null,
  "asaasRespondeu": true,
  "aviso": null
}
```

| Campo | Tipo | Observação |
|---|---|---|
| `conectado` | boolean | há chave salva e válida até onde se sabe |
| `ambiente` | `PRODUCAO` \| `SANDBOX` | |
| `apiKeyUltimos4` | string ou `null` | para mostrar "chave terminada em …" |
| `contaNome` | string ou `null` | razão social, senão nome de exibição, senão nome do titular da conta Asaas |
| `contaStatusKyc` | string ou `null` | situação cadastral no Asaas: `PENDING`, `AWAITING_APPROVAL`, `APPROVED`, `REJECTED` |
| `municipioIntegrado` | boolean ou `null` | o Asaas emite NFS-e no município da conta? `null` = não deu para saber agora |
| `syncStatus` | `ATIVO` \| `ERRO_AUTH` \| `DESCONECTADO` | `ERRO_AUTH`: o Asaas recusou a chave salva (revogada/expirada) |
| `conectadoEm` / `desconectadoEm` | `yyyy-MM-ddTHH:mm:ss` ou `null` | histórico |
| `asaasRespondeu` | boolean | os campos da conta acabaram de ser confirmados no Asaas (senão são os últimos guardados) |
| `aviso` | string ou `null` | ação que o dono precisa fazer; mostrar como alerta quando vier |

## `GET /api/financeiro/asaas/status`

Sem conexão: `conectado: false`, `syncStatus: "DESCONECTADO"`. Com conexão, consulta o Asaas em paralelo (situação
cadastral + município) com prazo total de 22 s; se o Asaas não responder, devolve 200 com os dados guardados e
`asaasRespondeu: false`. Com `syncStatus: "ERRO_AUTH"`, mostrar o `aviso` e o botão de desconectar/conectar de novo.

## `POST /api/financeiro/asaas/conectar`

```json
{ "apiKey": "$aact_prod_..." }
```

Valida a chave no Asaas, cadastra o webhook do Bokka na conta da clínica (nome "Bokka") e grava a chave cifrada.
Pode levar alguns segundos (até 3 consultas em paralelo + o cadastro do webhook).

## `POST /api/financeiro/asaas/desconectar`

Sem corpo. Remove o webhook no Asaas e apaga a chave do Bokka. Sem conexão, responde 200 com a situação atual.
Se o Asaas recusar a remoção (chave já revogada), a chave é apagada mesmo assim e vem `aviso` pedindo para remover o
webhook "Bokka" no painel do Asaas.

## Erros (formato padrão `ErroPadrao`)

| Status | `mensagem` | Quando |
|---|---|---|
| 400 | `{"apiKey": "Cole a chave de API do Asaas."}` ou tamanho inválido | validação do corpo |
| 400 | `{"apiKey": "Chave de API recusada pelo Asaas. Confira se copiou a chave inteira e se ela é da conta de produção."}` | chave inválida ou de outro ambiente |
| 400 | `A conta Asaas não tem e-mail cadastrado. Complete os dados comerciais no Asaas e tente novamente.` | conta sem e-mail (o webhook exige) |
| 400 | `O Asaas recusou o cadastro do webhook do Bokka. Confira no Asaas, em Integrações > Webhooks, se a conta já tem 10 webhooks e tente novamente.` | |
| 402 | (mensagens de sempre) | clínica bloqueada por falta de pagamento |
| 403 | `Somente o proprietário ou sócio pode gerenciar a conta Asaas da clínica.` | outro cargo |
| 403 + `codigo: "FORA_DO_PLANO"` | `A cobrança de pacientes pelo Asaas faz parte do plano Pro. Mude de plano para usar este recurso.` | conectar no Start |
| 409 | `Já existe uma conta Asaas conectada. Desconecte a conta atual antes de conectar outra.` | |
| 429 | `Muitas tentativas de conexão. Aguarde alguns minutos e tente novamente.` | mais de 10 tentativas em 15 min por clínica |
| 503 | `O Asaas não respondeu. Tente novamente em alguns minutos.` | Asaas fora do ar/lento/limite (nada é gravado; no desconectar, nada muda) |
| 503 | `A integração com o Asaas está indisponível no momento. Tente novamente mais tarde.` | servidor sem a configuração da integração |

O plano devolvido por `GET /api/assinatura/planos` ganhou o campo `asaasFinanceiro` (boolean), como `estoque` e `googleAgenda`.

## Webhook (não é para o Frontend)

`POST /api/public/webhooks/asaas-financeiro/{clinicaId}`, autenticado pelo token próprio da clínica no cabeçalho
`asaas-access-token` (comparação em tempo constante). Neste incremento só autentica e responde 200; o processamento
dos eventos vem no próximo.

Eventos assinados: criação, atualização, confirmação, recebimento, vencimento, remoção, estorno (em processamento, parcial
e total) e chargeback (aberto, em disputa, ganho). Clínica conectada antes do cartão de crédito tem o webhook atualizado
sozinha, em segundo plano, na próxima consulta de `GET /status` ou na próxima cobrança gerada. Não precisa reconectar.

## Configuração do servidor

| Propriedade | Variável | Produção |
|---|---|---|
| `asaas-financeiro.encryption-key` | `ASAAS_CLIENTES_ENCRYPTION_KEY` | 32 bytes em Base64 (`openssl rand -base64 32`). Vazia: rotas em 503. Inválida: o servidor não sobe. Nunca reaproveitar outra chave |
| `asaas-financeiro.ambiente` | `ASAAS_FINANCEIRO_AMBIENTE` | `PRODUCAO` (padrão `SANDBOX`) |
| `asaas-financeiro.webhook-base-url` | `ASAAS_FINANCEIRO_WEBHOOK_BASE_URL` | `https://api.bokka.com.br` (vazia: conectar em 503) |

Trocar a `ASAAS_CLIENTES_ENCRYPTION_KEY` depois de haver clínicas conectadas torna as chaves guardadas ilegíveis
(as clínicas precisam conectar de novo).
