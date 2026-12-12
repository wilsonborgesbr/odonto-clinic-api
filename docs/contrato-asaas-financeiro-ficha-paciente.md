# Contrato: cobrar pela ficha do paciente

Continuação de `docs/contrato-asaas-financeiro-cobrancas.md`. A cobrança continua sendo de uma conta a receber
(`POST /api/financeiro/asaas/cobrancas`, sem mudança). Este incremento traz 2 endpoints para a ficha do paciente:
gerar as contas a receber de um procedimento que ainda não tem e listar as contas do paciente com a situação da
cobrança.

**Regra de produto (mantida):** a integração soma, nunca obriga. Gerar a conta a receber é fluxo manual e não depende
do Asaas. Quem não usa o Asaas ganha só a opção de gerar a conta que faltou; quem não clica, não vê mudança.

## Fluxo sugerido na ficha

1. Bloco "Procedimentos": cada procedimento ganha a ação "Cobrar" quando:
   - o usuário pode cobrar (`usePodeCobrarAsaas()`: proprietário ou sócio, Asaas conectado e `ATIVO`, plano Pro/Master);
   - o procedimento não está `CANCELADO`;
   - o paciente não é de convênio (`tipoPaciente !== 'CONVENIO'`).
2. Ao clicar, buscar `GET .../cobrancas/paciente/{pacienteId}?procedimentoId={id}`:
   - **lista vazia:** o procedimento ainda não tem conta a receber. Oferecer "Gerar conta a receber" (pedir a data do
     primeiro vencimento se o procedimento não tiver `dataPrimeiroPagamento`) e, em seguida, seguir no passo abaixo;
   - **uma conta:** abrir o `CobrancaAsaasModal` dela;
   - **várias (parcelado):** escolher a parcela; sugerir a primeira com `saldo > 0` e `status` diferente de `PAGO` e
     `CANCELADO`. Uma cobrança por parcela; carnê com todas as parcelas fica para o incremento de parcelamento.
3. Procedimento criado na hora: o formulário atual, com valor e "data do primeiro pagamento", já gera as contas a
   receber ao salvar. Depois de salvar, a tela pode oferecer "Cobrar agora pelo Asaas?" e seguir o passo 2.

O "Gerar conta a receber" também pode aparecer para quem não usa o Asaas (permissão do financeiro), como melhoria do
fluxo manual: hoje, quem salva o procedimento sem a data fica sem a conta.

### Ajustes no `CobrancaAsaasModal` para a ficha

- Ele recebe o objeto `ContaReceber`. Na ficha, montar a partir do item da lista: `id = contaReceberId`, `valorTotal`,
  `valorPago`, `dataVencimento`, `descricao`, `pacienteId`.
- O link "corrigir o cadastro" do erro de CPF aponta para `/pacientes/{id}`, que já é a página atual. Na ficha, ele
  deve abrir a edição do paciente.
- Depois de gerar a cobrança ou de ela ser paga, invalidar também a consulta da ficha (lista abaixo).

## `POST /api/procedimentos/{id}/contas-receber`

Gera as contas a receber de um procedimento que ainda não tem nenhuma, pela **mesma regra** da criação do
procedimento: uma conta por parcela, vencimentos mensais a partir da data, descrição "Procedimento <nome>"
(mais " · parcela X/N"), forma de pagamento `DINHEIRO` e status `PENDENTE`.

Valor das parcelas: as N-1 primeiras recebem valor/N arredondado a 2 casas e a **última absorve a diferença**,
para a soma bater exatamente com o valor do procedimento. R$ 100 em 3 = 33,33 + 33,33 + 33,34; R$ 200 em 3 =
66,67 + 66,67 + 66,66. A mesma regra vale para a conta a receber e a conta a pagar parceladas criadas à mão.

```json
{ "dataPrimeiroVencimento": "2026-12-20" }
```

- Corpo opcional. Sem a data, vale a `dataPrimeiroPagamento` do procedimento.
- Se o procedimento não tinha `dataPrimeiroPagamento`, ela passa a ser a data informada. Se já tinha, continua a
  mesma (a data do pedido vale só para as contas geradas).
- Data no passado é aceita, como no cadastro manual de conta a receber.
- Permissão: `AUDITORIA_FINANCEIRA` (não exige a de procedimentos). Vale em qualquer plano: não é recurso do Asaas.
- Não chama o Asaas nem cria cobrança.

Resposta 201: a lista das contas criadas (mesmo formato de `GET /api/contas-receber`).

| Status | `mensagem` | Quando |
|---|---|---|
| 400 | `{"dataPrimeiroVencimento": "Informe a data do primeiro vencimento."}` | sem data no pedido nem no procedimento |
| 400 | `Informe o valor do procedimento antes de gerar a conta a receber.` | valor vazio ou zero |
| 400 | `Procedimento cancelado não gera conta a receber.` | |
| 400 | `Paciente de convênio: o pagamento é pelo convênio, sem conta a receber.` | |
| 403 | `Sem permissão para acessar este recurso.` | sem `AUDITORIA_FINANCEIRA` |
| 404 | `Procedimento não encontrado.` / `Paciente não encontrado.` | inclui outra clínica e paciente inativo |
| 409 | `Este procedimento já tem conta a receber.` | qualquer conta ligada ao procedimento, mesmo paga ou cancelada |
| 409 | `As contas a receber deste procedimento já estão sendo geradas. Confira em alguns segundos.` | clique duplo |

Garantia contra parcela em dobro: além da trava curta no procedimento, o banco tem um índice único das parcelas
geradas a partir de um procedimento. Se dois pedidos passarem juntos, o segundo recebe o 409 "já tem conta a receber"
e nada dele fica gravado. Contas criadas à mão não entram nesse índice: o cadastro manual continua igual.

## `GET /api/financeiro/asaas/cobrancas/paciente/{pacienteId}?procedimentoId={id}`

As contas a receber do paciente, por vencimento, com a cobrança Asaas mais recente de cada uma. `procedimentoId` é
opcional; vazio vale como ausente (todas as contas). Só lê o Bokka: não chama o Asaas e funciona mesmo com o Asaas desconectado (histórico).

```json
[
  {
    "contaReceberId": "6650...",
    "procedimentoId": "6640...",
    "descricao": "Procedimento Restauração em Resina · parcela 1/3",
    "valorTotal": 100.0,
    "valorPago": 30.0,
    "saldo": 70.0,
    "dataVencimento": "2026-12-20",
    "dataPagamento": null,
    "status": "PENDENTE",
    "parcelaAtual": 1,
    "numeroParcelas": 3,
    "formaPagamento": "PIX",
    "recebimentos": [],
    "cobranca": {
      "id": "6651...",
      "tipo": "PIX",
      "status": "PENDENTE",
      "valor": 70.00,
      "vencimento": "2026-12-20",
      "pagoEm": null,
      "linkPagamento": "https://www.asaas.com/i/pay_abc",
      "pagamentoEmDuplicidade": false,
      "valorExcedente": null,
      "canceladaPeloBokka": false
    }
  }
]
```

- `cobranca` é `null` quando a conta nunca teve cobrança no Asaas.
- `formaPagamento` (prevista) e `recebimentos` (histórico com a forma usada): ver `contrato-recebimentos-conta-receber.md`.
- `cobranca.status`: os mesmos do contrato de cobranças (`PENDENTE`, `VENCIDA`, `CONFIRMADA`, `RECEBIDA`, `CONTESTADA`, `ESTORNADA`,
  `REMOVIDA`). Para o Pix copia-e-cola e a linha digitável, abrir o modal (`GET .../cobrancas/conta/{id}`).
- Permissão: `AUDITORIA_FINANCEIRA`. Plano: Pro e Master (no Start, 403 com `codigo: "FORA_DO_PLANO"`).
- 404 `Paciente não encontrado.` para paciente de outra clínica. Paciente sem contas: `[]`.

## Fora deste incremento

- Permissão própria para a recepção cobrar (ex.: `COBRAR_PACIENTES`). Por enquanto, só proprietário e sócio veem o botão.
- Carnê/parcelamento pelo Asaas e cartão.
- Travas ao apagar ou editar um procedimento com cobrança aberta (entram junto com o cancelamento de cobrança).
