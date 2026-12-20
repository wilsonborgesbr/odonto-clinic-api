# Contrato: cobrança de pacientes pelo Asaas (Pix, boleto e cartão de crédito)

Incremento 2 da integração Asaas Financeiro. Pré-requisito: a clínica conectou a conta Asaas
(`docs/contrato-asaas-financeiro-conexao.md`).

**Regra de produto:** a cobrança pelo Asaas é uma opção A MAIS dentro da conta a receber. Quem não conecta o Asaas, ou
não usa isso numa conta específica, continua no fluxo manual de hoje, sem nenhum campo novo nem mudança de
comportamento. Gerar a cobrança não altera a conta a receber; só o pagamento confirmado pelo Asaas dá a baixa.

## Regras comuns

- Permissão: `AUDITORIA_FINANCEIRA` (proprietário e sócio já têm). Sem ela: 403 `Sem permissão para acessar este recurso.`
- Plano: Pro e Master. No Start: 403 com `codigo: "FORA_DO_PLANO"` (as duas rotas).
- Clínica bloqueada por falta de pagamento: 402 de sempre.
- Sugestão de tela: botão "Cobrar pelo Asaas" na conta a receber, só quando `GET /api/financeiro/asaas/status`
  devolver `conectado: true` e `syncStatus: "ATIVO"`. Sem isso, a conta a receber fica exatamente como hoje.

## `POST /api/financeiro/asaas/cobrancas`

```json
{ "contaReceberId": "6650...", "tipo": "PIX", "vencimento": "2026-12-20" }
```

| Campo | Obrigatório | Observação |
|---|---|---|
| `contaReceberId` | sim | conta a receber da clínica |
| `tipo` | sim | `PIX`, `BOLETO` ou `CREDIT_CARD` (cartão de crédito) |
| `vencimento` | não | `yyyy-MM-dd`, hoje ou depois. Sem ele: o vencimento da conta; se já passou, hoje |

- **Valor:** o saldo em aberto da conta (`valorTotal - valorPago`). Não vem no pedido.
- **Quem paga:** se o paciente tem responsável com nome e CPF preenchidos, o responsável; senão, o próprio paciente.
  O CPF é conferido (dígitos) antes de chamar o Asaas.
- **Cliente no Asaas:** se a conta Asaas da clínica já tem um cliente com o mesmo CPF, ele é reaproveitado sem mudar
  nada do que a clínica cadastrou lá. Os clientes criados pelo Bokka são atualizados quando o cadastro do paciente muda.
- **Descrição enviada ao Asaas:** sempre genérica, "Atendimento odontológico" (mais "parcela X de N" quando a conta é
  parcela). Nunca a descrição da conta, que pode ter dado clínico.
- **Notificações do Asaas ao paciente** (e-mail, SMS, WhatsApp): o Bokka não mexe; vale o que a clínica configurou
  no painel do Asaas.
- **Cartão de crédito:** a resposta traz só o `linkPagamento` (`pix` e `boleto` sempre `null`). O paciente digita o
  cartão na página do Asaas; nenhum dado de cartão passa pelo Bokka. É à vista: o parcelamento do Asaas não é usado.
- **Clique duplo:** com uma cobrança em aberto na conta, pedir de novo o mesmo tipo devolve a mesma cobrança (200).

Resposta 200 (também do GET abaixo):

```json
{
  "id": "6651...",
  "contaReceberId": "6650...",
  "tipo": "PIX",
  "status": "PENDENTE",
  "valor": 200.00,
  "valorLiquido": null,
  "taxaAsaas": null,
  "vencimento": "2026-12-20",
  "pagoEm": null,
  "linkPagamento": "https://www.asaas.com/i/pay_abc",
  "boletoUrl": "https://www.asaas.com/b/pdf/pay_abc",
  "pix": { "copiaECola": "000201...", "qrCodeBase64": "iVBORw0KGgo...", "expiraEm": "2026-12-21T23:59:59" },
  "boleto": null,
  "pagamentoEmDuplicidade": false,
  "criadaEm": "2026-12-08T17:30:00",
  "valorExcedente": null,
  "canceladaPeloBokka": false,
  "creditoPrevistoEm": null,
  "valorDevolvido": null
}
```

| Campo | Observação |
|---|---|
| `status` | `PENDENTE`, `VENCIDA`, `CONFIRMADA`, `RECEBIDA`, `CONTESTADA`, `ESTORNADA`, `REMOVIDA` |
| `pix` | só em cobrança PIX em aberto; `qrCodeBase64` é PNG (`data:image/png;base64,` + valor) |
| `boleto` | só em cobrança BOLETO em aberto: `linhaDigitavel`, `codigoBarras` |
| `pix`/`boleto` nulos com cobrança PIX ou BOLETO em aberto | o Asaas não respondeu a tempo: mostrar `linkPagamento` (página do Asaas com Pix e boleto) e oferecer "atualizar" (GET) |
| `creditoPrevistoEm` | `yyyy-MM-dd`: dia em que o Asaas prevê liberar o dinheiro ("a receber em dd/mm"). Só vem preenchido com a cobrança `CONFIRMADA`; quando o dinheiro cai (`RECEBIDA`), volta a `null`. Na prática, é o cartão: cerca de 32 dias |
| `valorDevolvido` | total já devolvido ao paciente em estornos parciais feitos no painel do Asaas; `null` se não houve |
| `valorLiquido`, `taxaAsaas` | preenchidos quando o pagamento é confirmado |
| `pagamentoEmDuplicidade` | `true`: o paciente pagou no Asaas mais do que o saldo da conta (já quitada, cancelada ou recebida em parte por outro meio). Só o saldo foi somado; a tela deve avisar (pode ser caso de devolução) |
| `valorExcedente` | quanto foi pago a mais que o saldo; `null` se não houve |
| `canceladaPeloBokka` | `true`: o Bokka removeu a cobrança no Asaas porque a conta foi recebida, quitada, cancelada ou apagada por fora (ver `contrato-recebimentos-conta-receber.md`) |

Erros (formato padrão `ErroPadrao`):

| Status | `mensagem` | Quando |
|---|---|---|
| 400 | `{"tipo": "Escolha Pix, boleto ou cartão de crédito."}` / `{"contaReceberId": "Informe a conta a receber."}` | validação |
| 400 | `{"vencimento": "A data de vencimento não pode estar no passado."}` | |
| 400 | `Esta conta a receber já está paga.` / `Esta conta a receber está cancelada.` / `Esta conta a receber não tem saldo em aberto para cobrar.` | |
| 400 | `O CPF do paciente está vazio ou inválido. Corrija o cadastro do paciente para gerar a cobrança.` | levar ao cadastro do paciente |
| 400 | `O CPF do responsável pelo paciente está inválido. Corrija o cadastro do paciente para gerar a cobrança.` | |
| 400 | `O nome do paciente está vazio. Corrija o cadastro do paciente para gerar a cobrança.` | |
| 400 | `O Asaas recusou a cobrança.` + o motivo do Asaas (ex.: valor mínimo) | números de 11 dígitos ou mais (CPF, CNPJ, telefone) chegam como `***` |
| 404 | `Conta a receber não encontrada.` | inclui conta de outra clínica |
| 409 | `Conecte a conta Asaas da clínica antes de gerar cobranças pelo Asaas.` | |
| 409 | `O Asaas recusou a chave salva (revogada ou expirada). Desconecte e reconecte utilizando uma nova chave de API.` | a conexão passa a `ERRO_AUTH` |
| 409 | `Esta conta já tem uma cobrança Pix em aberto no Asaas. ...` (ou "por boleto", ou "no cartão de crédito") | pediu outro tipo |
| 409 | `Já existe uma cobrança em processamento para esta conta. Aguarde alguns segundos e verifique novamente.` | dois cliques simultâneos |
| 503 | `O Asaas não respondeu. Tente novamente em alguns minutos.` | tentar de novo é seguro (não duplica). Se a cobrança chegou a ser criada e o paciente já pagou, a nova tentativa devolve a cobrança `RECEBIDA` e a baixa já é dada |

## `GET /api/financeiro/asaas/cobrancas/conta/{contaReceberId}`

A cobrança mais recente da conta, no mesmo formato. Em aberto, traz o Pix ou a linha digitável atualizados do Asaas.
404 `Esta conta a receber ainda não tem cobrança no Asaas.` quando não há cobrança, e 404 `Conta a receber não
encontrada.` para conta inexistente ou de outra clínica.

## O que o webhook faz com a conta a receber (sem tela própria)

| Evento do Asaas | Cobrança | Conta a receber |
|---|---|---|
| Pagamento recebido/confirmado | `RECEBIDA` / `CONFIRMADA` | soma o valor em `valorPago` (no máximo o saldo) e grava um recebimento `ASAAS` com a forma (Pix, boleto, cartão de crédito; recebida em dinheiro no painel: `DINHEIRO`); quitou o saldo: `PAGO` com `dataPagamento` = dia do pagamento no Asaas |
| Pagamento maior que o saldo (conta recebida em parte por fora) | idem + `pagamentoEmDuplicidade: true` e `valorExcedente` | soma só o saldo e quita |
| Pagamento com a conta já quitada ou cancelada | idem + `pagamentoEmDuplicidade: true`, `valorExcedente` = valor pago | não muda |
| Estorno | `ESTORNADA` | desfaz só o que esta cobrança somou (o recebimento fica no histórico com `estornadoEm`); deixou de cobrir: volta a `PENDENTE` |
| Estorno em processamento | não muda | não muda (ainda pode ser negado; a baixa só é desfeita no estorno concluído) |
| Estorno parcial concluído | continua `RECEBIDA` ou `CONFIRMADA`, com `valorDevolvido` | o devolvido sai primeiro do `valorExcedente`; o resto sai do recebimento e do `valorPago`. Deixou de cobrir: volta a `PENDENTE` |
| Contestação no cartão (chargeback) aberta ou em disputa | `CONTESTADA` | desfaz a baixa, como no estorno |
| Disputa ganha pela clínica | volta a `CONFIRMADA` e depois a `RECEBIDA` | refaz a baixa, com a data do pagamento original. Cobrança nova gerada durante a disputa é cancelada no Asaas. Conta já recebida por fora: não soma e marca `pagamentoEmDuplicidade` |
| Disputa perdida | `ESTORNADA` | não muda (a baixa já tinha sido desfeita) |
| Vencida | `VENCIDA` (nunca rebaixa uma paga) | não muda |
| Removida no Asaas | `REMOVIDA` (a conta pode receber nova cobrança) | não muda |

`CONTESTADA` não ocupa a conta: dá para gerar outra cobrança enquanto a disputa corre (pode levar meses).

Reentregas do mesmo evento não somam de novo. Cobranças criadas direto no painel do Asaas são registradas e ignoradas
(a conciliação delas é uma fase futura).

## Fora deste incremento

Parcelamento pelo Asaas (no cartão inclusive), venda na maquininha do Asaas, cancelar cobrança pelo Bokka, nota fiscal e extrato/conciliação.
Atenção: hoje a conta a receber pode ser apagada ou editada com uma cobrança aberta no Asaas; isso será tratado junto
com o cancelamento.
