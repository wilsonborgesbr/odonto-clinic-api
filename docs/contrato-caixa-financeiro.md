# Contrato: base da tela de caixa (saldo do Asaas, versão do financeiro e valor líquido)

Três peças de backend para a tela `/financeiro/auditoria`:
- mostrar o saldo real da conta Asaas da clínica;
- recarregar sozinha quando algo muda;
- contar os pagamentos do Asaas pelo valor líquido (depois da taxa).

Fora daqui, ainda em desenho: incorporar o saldo do Asaas no "Caixa disponível" (toggle B).

## `GET /api/financeiro/asaas/saldo`

Saldo disponível da conta Asaas inteira da clínica (inclui o que não veio de pacientes do Bokka), antes de qualquer
saque ou transferência para o banco.

```json
{ "disponivel": true, "saldo": 1234.56, "consultadoEm": "2026-12-11T12:00:00", "motivo": null }
```

Sem dar para consultar agora, **sempre 200**:

```json
{ "disponivel": false, "saldo": null, "consultadoEm": null, "motivo": "ASAAS_INDISPONIVEL" }
```

| `motivo` | Quando | Sugestão de texto |
|---|---|---|
| `SEM_CONEXAO` | a clínica não conectou o Asaas (o Asaas nem é chamado) | "Conecte o Asaas para ver o saldo." |
| `CHAVE_RECUSADA` | o Asaas recusou a chave (a conexão passa a `ERRO_AUTH`) | "Reconecte o Asaas com uma chave nova." |
| `ASAAS_INDISPONIVEL` | Asaas fora, lento (mais de 4 s) ou com erro | "Saldo indisponível agora." |

- **Guardado por 60 s por clínica.** `consultadoEm` é quando o Asaas respondeu, no horário de Brasília (sem fuso na string), e serve para "atualizado às HH:MM" ou "há X s".
- Uma falha fica guardada só 15 s, para o saldo voltar logo sem martelar um Asaas fora do ar.
- **Descartado na hora** quando chega um webhook de pagamento, estorno ou outro movimento de dinheiro da clínica, inclusive
  de cobrança criada direto no painel do Asaas. Na próxima leitura, consulta o Asaas de novo.
- Threads próprias, separadas das de cobrança: um Asaas lento no saldo não atrasa a geração de Pix e boleto.
- Permissão: **só proprietário e sócio**.
  - Outros cargos: 403 `Somente o proprietário ou sócio pode ver o saldo da conta Asaas da clínica.`
  - Sem login: 403.
  - Plano Start: 403 com `codigo: "FORA_DO_PLANO"`, como o resto do Asaas.
- O cache fica na memória do servidor. Com mais de uma instância do backend, cada uma tem o seu (hoje é uma só).

## `GET /api/financeiro/versao`

```json
{ "versao": 42, "atualizadoEm": "2026-12-11T15:00:03.120" }
```

- Sobe a cada conta a receber ou a pagar:
  - criada (inclusive as parcelas e as geradas por procedimento);
  - editada;
  - recebida (baixa manual, edição para paga, baixa do Asaas, taxa do Asaas que chegou depois);
  - estornada (no todo ou em parte) ou contestada no cartão, e a volta da disputa ganha;
  - com a previsão de crédito do cartão mudando ou caindo;
  - excluída.
- Por clínica. Clínica sem nenhuma mudança ainda: `{"versao": 0, "atualizadoEm": null}`.
- Não consulta o Asaas, e é só uma leitura por id no banco.
- Uso sugerido:
  - a cada 10 s, buscar a versão;
  - se mudou desde a última, recarregar as listas (`/api/contas-receber`, `/api/contas-pagar`) e o saldo;
  - com a aba escondida (`document.hidden`), pode pausar.
- Permissão: `AUDITORIA_FINANCEIRA` (a mesma da tela).

## Valor líquido no recebimento

Cada item de `recebimentos` (ver `contrato-recebimentos-conta-receber.md`) ganha:

| Campo | `MANUAL` / `EDICAO` | `ASAAS` |
|---|---|---|
| `taxaAsaas` | `null` | taxa do Asaas sobre o pagamento inteiro (`value - netValue`) |
| `valorLiquido` | igual a `valor` | `valor - taxaAsaas`, nunca abaixo de zero |

- **Pago acima do saldo:** a taxa inteira sai do que entrou na conta, com piso em zero (decisão do Wilson). Exemplo: o
  paciente paga 100 com taxa de 1,99 e só 60 entram na conta. O recebimento fica com `valor` 60 e `valorLiquido` 58,01,
  que é o que sobra no Asaas: 98,01 creditados menos os 40 a devolver.
- **Taxa que chega depois:** se o Asaas não mandou o líquido no primeiro evento (ex.: cartão confirmado), `taxaAsaas` e
  `valorLiquido` ficam `null` até um evento seguinte trazê-lo. Aí são preenchidos uma única vez, e a versão sobe.
- Líquido sem sentido (maior que o valor ou negativo) é ignorado: fica `null`.
- Recebimentos gravados antes deste campo: `valorLiquido` `null`; usar `valor`.
- **Cartão de crédito:** a conta fica `PAGO` no dia em que o paciente paga, mas o saldo do Asaas só sobe cerca de 32 dias
  depois. Enquanto isso, o recebimento traz `creditoPrevistoEm` (ver `contrato-recebimentos-conta-receber.md`): somar os
  recebimentos com esse campo preenchido dá o "a receber do cartão" e explica a diferença entre o caixa e o saldo.
- **Estorno parcial:** `valor` e `valorLiquido` já vêm reduzidos. O Asaas não devolve a taxa.

## Para o Frontend: somar o caixa por recebimento (baixa parcial na hora)

O backend usa esta mesma regra no gráfico de produtividade e nos relatórios (`AgregacaoDiariaService.resumirPagamentos`).
Se ela mudar em `lib/caixa.ts`, precisa mudar lá também: `RegraCaixaMongoLocalTest` compara os dois ao centavo com uma
massa gerada pelo próprio `caixa.ts` (`src/test/resources/caixa/gerar-paridade.mjs`).

Divisão por forma de pagamento (relatório de faturamento): a forma de um recebimento é `forma ?? formaPrevista`. A `forma`
só é nula na baixa manual pelo contrato antigo (`?valor=`); nesse caso vale a forma prevista da conta, gravada no
recebimento. Os totais não dependem da forma.

A listagem `GET /api/contas-receber` já traz `recebimentos` em cada conta. Para "Receita do mês", "Caixa disponível" e o
fluxo de 6 meses contarem a baixa parcial no dia em que ela acontece:

1. Somar `valorLiquido ?? valor` de cada recebimento pelo mês de `recebimento.data`, **pulando os com `estornadoEm`**.
   O `valorPago` da conta já descontou o estorno; o registro fica só para o histórico.
2. `data` por origem:
   - `MANUAL`: a data informada na baixa;
   - `ASAAS`: o dia do pagamento no Asaas;
   - `EDICAO`: o dia em que a conta foi marcada como paga.
3. Contas de antes do histórico:
   - `semHistorico = valorPago - soma(valor dos recebimentos não estornados)`.
   - Se for maior que zero e a conta estiver `PAGO`, contar no mês da `dataPagamento`, como hoje.
   - Se for maior que zero e a conta não estiver `PAGO`, não há data: fica fora da receita do mês. Continua no "Saldo a
     receber", que usa `valorPago`.
4. Contas a pagar não mudam: não têm baixa parcial nem histórico (status `PAGO` + `dataPagamento`).
