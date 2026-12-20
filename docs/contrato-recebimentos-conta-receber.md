# Contrato: recebimentos da conta a receber (forma usada e histórico)

Base de backend para o modal "Registrar pagamento" perguntar a forma de pagamento usada e para o selo "bateu / mudou".
Também cobre o conflito entre a baixa manual e uma cobrança Asaas aberta na mesma conta.

## Regras

- Toda conta a receber passa a ter `recebimentos`: o histórico de cada valor recebido. `valorPago` continua sendo o
  acumulado (soma dos recebimentos não estornados, para as contas criadas daqui pra frente).
- Contas antigas não têm histórico: `recebimentos` vem `null` (ou começa a partir do primeiro recebimento novo). Se
  `valorPago` for maior que a soma do histórico, a diferença é "recebido antes do histórico".
- Três origens:
  - `MANUAL`: botão "Receber".
  - `EDICAO`: conta marcada como paga na edição. O saldo é recebido com a forma da própria conta.
  - `ASAAS`: pagamento de cobrança Pix/boleto, gravado pelo webhook.
- A forma prevista é a `formaPagamento` da conta. Cada recebimento guarda uma cópia dela (`formaPrevista`), para a
  comparação não mudar se a conta for editada depois.
- Nenhuma baixa (manual, edição ou Asaas) soma além do saldo. Baixas simultâneas na mesma conta não se sobrescrevem.

## `PATCH /api/contas-receber/{id}/pagamento` (baixa manual)

Corpo JSON (contrato novo):

```json
{ "valor": 150.00, "formaPagamento": "CARTAO_CREDITO", "data": "2026-12-09" }
```

| Campo | Regra |
|---|---|
| `valor` | obrigatório, maior que zero depois de arredondado a centavos (0,001 é recusado), no máximo o saldo em aberto |
| `formaPagamento` | obrigatório: `DINHEIRO`, `PIX`, `CARTAO_CREDITO`, `CARTAO_DEBITO`, `CONVENIO`, `BOLETO`, `TRANSFERENCIA` |
| `data` | opcional; sem ela vale hoje (Brasília). Não pode ser futura. Quitando, vira a `dataPagamento` da conta |

Contrato antigo, que continua valendo: `PATCH .../pagamento?valor=150` sem corpo. Grava o recebimento sem forma
(`forma: null`, `formaConfere: null`). Com corpo e `?valor=` juntos, vale o corpo.

Resposta 200: a conta inteira, com `recebimentos`:

```json
{
  "id": "6650...",
  "valorTotal": 300.0,
  "valorPago": 150.0,
  "formaPagamento": "PIX",
  "status": "PENDENTE",
  "recebimentos": [
    {
      "id": "1f0c...",
      "valor": 150.0,
      "valorDevolvido": null,
      "taxaAsaas": null,
      "valorLiquido": 150.0,
      "forma": "CARTAO_CREDITO",
      "formaPrevista": "PIX",
      "formaConfere": false,
      "data": "2026-12-09",
      "creditoPrevistoEm": null,
      "origem": "MANUAL",
      "registradoPorUserId": "6600...",
      "registradoPorNome": "Wilson Borges",
      "asaasPaymentId": null,
      "registradoEm": "2026-12-09T15:42:10.123",
      "estornadoEm": null
    }
  ]
}
```

- `formaConfere`: `true` = bateu, `false` = mudou, `null` = sem forma informada (contrato antigo) ou conta sem forma.
- `registradoPorNome` é `"Asaas"` nos recebimentos do webhook.
- `valorLiquido`: o que fica para a clínica. Fora do Asaas (`MANUAL`, `EDICAO`) é igual a `valor` e `taxaAsaas` é `null`.
  No `ASAAS`, é `valor` menos a taxa do Asaas (ver `contrato-caixa-financeiro.md`). Pode vir `null` num pagamento do
  Asaas cuja taxa ainda não chegou e nos recebimentos gravados antes deste campo: usar `valor` nesses casos.
- `estornadoEm` só aparece em recebimento do Asaas estornado depois ou contestado no cartão (chargeback). O valor já saiu
  de `valorPago`; o registro fica no histórico (riscado na tela, por exemplo). Se a clínica ganhar a disputa, o dinheiro
  entra de novo como **outro** recebimento, com a `data` do pagamento original.
- `creditoPrevistoEm`: só no `ASAAS`, quando o paciente já pagou mas o dinheiro ainda não caiu (cartão: cerca de 32
  dias). É o "a receber em dd/mm". Volta a `null` quando o dinheiro cai.
- `valorDevolvido`: só no `ASAAS` com estorno parcial. `valor` e `valorLiquido` **já vêm sem** essa parte; não descontar
  de novo.

Erros:

| Status | `mensagem` | Quando |
|---|---|---|
| 400 | `{"valor": "Informe o valor recebido."}` / `{"valor": "Valor recebido deve ser maior que zero."}` | corpo |
| 400 | `{"formaPagamento": "Informe a forma de pagamento usada."}` | corpo sem forma |
| 400 | `{"valor": "O valor recebido não pode passar o saldo em aberto (R$ 70,00)."}` | acima do saldo |
| 400 | `{"data": "A data do recebimento não pode estar no futuro."}` | |
| 400 | `Esta conta a receber já está paga.` / `Esta conta a receber está cancelada.` | ex.: tela desatualizada depois de um Pix |
| 400 | `Valor recebido deve ser maior que zero.` | contrato antigo sem `?valor=` ou com valor ≤ 0 |
| 404 | `Conta a receber não encontrada.` | inclui conta de outra clínica |
| 409 | `Esta conta foi alterada por outra operação. Atualize os dados e tente novamente.` | raríssimo: concorrência que não resolveu em 5 tentativas |

Permissão: `AUDITORIA_FINANCEIRA` (sem mudança).

## Edição da conta (`PUT /api/contas-receber/{id}`)

- Grava só os campos da tela. O histórico e as marcas internas do Asaas não são mais regravados pela edição; antes,
  uma edição no mesmo instante de uma baixa podia apagar a baixa.
- Mudar o status para `PAGO` com saldo em aberto cria um recebimento `EDICAO` com o saldo e a `formaPagamento` enviada
  na edição. Conta já coberta não ganha recebimento.
- `recebimentos` no corpo do POST/PUT é ignorado (só leitura).

## Conflito com cobrança Asaas aberta (correção do item 1)

Quando a conta é recebida por fora do Asaas, a cobrança Asaas em aberto dela é **cancelada no Asaas**. Vale para:
baixa manual (total ou parcial), edição para `PAGO` ou `CANCELADO`, edição que muda o `valorTotal` (desconto ou acréscimo:
a cobrança ficou com o valor antigo) e exclusão da conta. A cobrança local fica `REMOVIDA`
com `canceladaPeloBokka: true`.

- Baixa parcial: a cobrança antiga cobrava o saldo anterior. Para cobrar o resto, é só gerar outra; ela sai pelo saldo
  novo.
- O cancelamento é tentativa única e nunca bloqueia nem atrasa a baixa além de ~8 s. Nestes casos a cobrança continua
  aberta e a baixa manual vale mesmo assim:
  - Asaas fora do ar;
  - chave recusada (a conexão vira `ERRO_AUTH`);
  - cobrança já paga no Asaas (o Asaas recusa a remoção);
  - cobrança ainda sendo criada;
  - clínica sem conexão ativa.
- Se o paciente pagar uma cobrança que não pôde ser cancelada:
  - Conta com saldo menor que o pago: soma só o saldo. A conta quita; o resto fica na cobrança como `valorExcedente`,
    com `pagamentoEmDuplicidade: true`.
  - Conta já quitada ou cancelada: nada é somado; `valorExcedente` = valor inteiro.
  - O estorno desse pagamento desfaz só o que ele somou.

Campos novos na cobrança (`GET .../cobrancas/conta/{id}` e `cobranca` da ficha):

| Campo | Observação |
|---|---|
| `valorExcedente` | quanto o paciente pagou a mais que o saldo (a devolver); `null` se não houve |
| `canceladaPeloBokka` | `true`: removida no Asaas porque a conta foi recebida, quitada, cancelada ou apagada por fora |

Sugestão de texto para a tela:
- `canceladaPeloBokka`: "Cobrança cancelada no Asaas porque a conta foi recebida por outro meio."
- `valorExcedente`: "O paciente pagou R$ X a mais pelo Asaas. Avalie a devolução."

## Forma de pagamento prevista no procedimento

- `Procedimento.formaPagamento` (opcional, mesmo enum). As contas geradas a partir do procedimento (na criação e no
  "Gerar conta a receber") saem com ela. Sem ela, continuam em `DINHEIRO`, como antes.
- Edição do procedimento: sem o campo, a forma atual é mantida (a tela que ainda não manda o campo não a apaga). Com o
  campo, troca. As contas já geradas não mudam (cada uma tem a sua forma, editável).
- `Agendamento.formaPagamento` (opcional): o agendamento do tipo `PROCEDIMENTO` repassa ao procedimento que ele cria.

## Ficha do paciente (`GET /api/financeiro/asaas/cobrancas/paciente/{pacienteId}`)

Cada conta ganha `formaPagamento` (prevista) e `recebimentos` (mesmo formato acima; `[]` sem histórico). A `cobranca`
ganha `valorExcedente` e `canceladaPeloBokka`.

## Para o Frontend

1. Modal "Registrar pagamento":
   - select de forma, pré-selecionado com a `formaPagamento` da conta;
   - data opcional (padrão hoje);
   - enviar o corpo JSON.
2. Histórico: lista de `recebimentos` com selo "bateu" (`formaConfere: true`) ou "mudou: previsto X, pago Y" (`false`).
   - `null`: "forma não informada".
3. Cobrança: textos de `canceladaPeloBokka` e `valorExcedente`.
4. Formulário de procedimento e de agendamento: campo "Forma de pagamento prevista".
