# Contrato: módulo de Relatórios (Fases 1, 2 e 3)

Nove rotas `GET` das Fases 1 e 2, todas em `/api/relatorios` (as da Fase 3, comissões e faturamento por dentista, estão nas seções 14 a 22):

| Rota | Permissão | Start | Pro, Master, teste grátis e cortesia |
|---|---|---|---|
| `/produtividade/dentistas` | `AGENDAMENTOS` | 403 `FORA_DO_PLANO` | completo |
| `/faturamento` | `AUDITORIA_FINANCEIRA` | modo resumido | completo |
| `/fluxo-caixa` | `AUDITORIA_FINANCEIRA` | 403 `FORA_DO_PLANO` | completo |
| `/dre` | `AUDITORIA_FINANCEIRA` | 403 `FORA_DO_PLANO` | completo |
| `/inadimplencia` | `AUDITORIA_FINANCEIRA` | modo resumido | completo |
| `/procedimentos` | `PROCEDIMENTOS` | 403 `FORA_DO_PLANO` | completo |
| `/retencao` | `PACIENTES` e `AGENDAMENTOS` (as duas) | 403 `FORA_DO_PLANO` | completo |
| `/origem-pacientes` | `PACIENTES` (a receita só com `AUDITORIA_FINANCEIRA` também) | 403 `FORA_DO_PLANO` | completo |
| `/estoque` | `ESTOQUE` | 403 `FORA_DO_PLANO` | completo |

As rotas da Fase 2 (seções 8 a 11) não têm comparação nem série: só `de` e `ate`, com o teto de 60 meses. Qualquer outra rota em `/api/relatorios` pede `AUDITORIA_FINANCEIRA` e, no Start, responde 403 `FORA_DO_PLANO`.

A produtividade geral da clínica continua em `GET /api/dashboard/produtividade` (docs/contrato-grafico-produtividade.md).

O plano informa o recurso em `GET /api/assinatura/planos`, no campo `relatoriosAvancados` (Start `false`; Pro e Master `true`).

## 1. Regras comuns

**Clínica.** É sempre a do usuário logado. Nenhuma rota recebe `clinicaId`.

**Período (`de` e `ate`).** Formato `AAAA-MM-DD`, os dois dias inclusos.
- Sem os dois: mês atual inteiro, do dia 1 ao último dia. Informar só um deles é erro 400.
- Dias futuros são aceitos. Para "Este mês" e "Este ano" com comparação, envie `ate` = hoje: assim o anterior é cortado no mesmo dia.
- Teto: 731 dias com `granularidade=DIA`; 60 meses (contando os meses de `de` e de `ate`) nos demais casos.

**Comparação (`comparar`).** `NENHUM` (padrão), `ANTERIOR` ou `CUSTOM`.
- `ANTERIOR`, quando `de` é dia 1: volta a quantidade de meses que o período abrange. De 01/12 a 17/12 compara com 01/11 a 17/11; de 01/10 a 31/12 compara com 01/07 a 30/09.
- `ANTERIOR`, nos demais casos: a mesma quantidade de dias, imediatamente antes. De 10/12 a 16/12 compara com 03/12 a 09/12.
- `CUSTOM`: exige `compDe` e `compAte`, com o mesmo teto do período principal (731 dias com `granularidade=DIA`, 60 meses nos demais). O tamanho pode ser diferente do período principal.
- `compDe` e `compAte` são ignorados quando `comparar` não é `CUSTOM`.
- Sem comparação, `periodoAnterior`, `anterior` e `variacao` vêm `null`.

**Variação.** Uma casa decimal.
- Valores e quantidades: porcentagem sobre o anterior. `null` quando o anterior é zero ou negativo, ou quando falta um dos lados.
- `comparecimento` e `margem`: diferença em pontos percentuais. `null` quando falta um dos lados.

**Formatos.** Dinheiro e porcentagem são números com até 2 casas (`1234.5`). Porcentagem vem de 0 a 100, não de 0 a 1. Datas em `AAAA-MM-DD`.

**Séries.** Vêm em ordem, sem buraco: dia ou mês sem movimento aparece com zero.
- `chave`: `AAAA-MM-DD` (dia) ou `AAAA-MM` (mês).
- `inicio` e `fim`: os dias daquele ponto que estão dentro do período. Um mês cortado pelo período vem com o pedaço que entrou.

**Regra do dinheiro recebido.** A mesma do Financeiro e do Dashboard (docs/contrato-caixa-financeiro.md):
- cada recebimento não estornado conta no dia dele, mesmo com a conta ainda em aberto;
- `receitaBruta` é o valor recebido, já sem o que foi devolvido em estorno parcial;
- `taxas` é a taxa do Asaas. `receitaBruta - taxas = receitaLiquida` fecha sempre ao centavo;
- conta paga antes de existir o histórico conta no dia do pagamento, com taxa zero;
- `receitaLiquida` é o número que bate com a receita do Financeiro e com a métrica Faturamento do Dashboard.

**Privacidade.** Nenhuma rota devolve CPF, telefone, e-mail ou dado clínico. A descrição da conta fica de fora de propósito: nas parcelas geradas ela traz o nome do procedimento.

## 2. Erros

| Status | Quando | Corpo |
|---|---|---|
| 400 | parâmetro inválido | `mensagem` é um objeto `{ "campo": "texto" }` |
| 400 | `pagina` ou `tamanho` que não é número | `mensagem`: "Dados inválidos. Confira os campos e tente novamente." |
| 402 | assinatura bloqueada | igual ao resto do sistema |
| 403 | sem a permissão | `mensagem`: "Sem permissão para acessar este recurso." |
| 403 | fora do plano | `codigo`: `FORA_DO_PLANO`, `mensagem`: "Os relatórios avançados fazem parte do plano Pro. Mude de plano para usar este recurso." |
| 404 | `dentistaId` inexistente ou de outra clínica | `mensagem`: "Dentista não encontrado." |

```json
{
  "timestamp": "2026-12-17T10:00:00",
  "status": 400,
  "erro": "Erro de Validação",
  "mensagem": { "ate": "A data final não pode ser antes da inicial." },
  "path": "/api/relatorios/dre"
}
```

| Campo | Mensagem |
|---|---|
| `de`, `ate`, `compDe`, `compAte` | "Data inválida. Use o formato AAAA-MM-DD." |
| o que faltou entre `de` e `ate` | "Informe a data inicial e a data final." |
| o que faltou entre `compDe` e `compAte` | "Informe o período de comparação." |
| `ate`, `compAte` | "A data final não pode ser antes da inicial." |
| `ate`, `compAte` | "O período diário vai até 731 dias. Use um período menor ou a visão mensal." |
| `ate`, `compAte` | "O período vai até 60 meses. Escolha um período menor." |
| `ate` (inadimplência) | "A data de corte não pode ser depois de hoje." |
| `comparar`, `granularidade`, `formaPagamento`, `origem`, `faixa` | "Valor inválido. Use um de: ..." |
| `incluirPrevisto` | "Valor inválido. Use true ou false." |
| `semConsultaHa` (retenção) | "Valor inválido. Use 6 ou 12." |
| `pagina` | "A página vai de 0 a 10000." |
| `tamanho` | "O tamanho da página vai de 1 a 100." |

## 3. GET `/api/relatorios/produtividade/dentistas`

Parâmetros: `de`, `ate`, `comparar`, `compDe`, `compAte`, `dentistaId` (opcional; filtra um dentista).

```json
{
  "periodo": { "de": "2026-12-01", "ate": "2026-12-17" },
  "periodoAnterior": { "de": "2026-11-01", "ate": "2026-11-17" },
  "totais": {
    "agendamentos": 60, "realizadas": 45, "faltas": 5, "canceladas": 6, "emAberto": 4,
    "comparecimento": 90.0, "pacientesAtendidos": 38
  },
  "anterior": {
    "agendamentos": 50, "realizadas": 40, "faltas": 10, "canceladas": 0, "emAberto": 0,
    "comparecimento": 80.0, "pacientesAtendidos": 35
  },
  "variacao": {
    "agendamentos": 20.0, "realizadas": 12.5, "faltas": -50.0, "canceladas": null,
    "comparecimento": 10.0, "pacientesAtendidos": 8.6
  },
  "dentistas": [
    {
      "dentistaId": "665f...",
      "nome": "Ana Souza",
      "ativo": true,
      "atual": { "agendamentos": 60, "realizadas": 45, "faltas": 5, "canceladas": 6, "emAberto": 4, "comparecimento": 90.0, "pacientesAtendidos": 38 },
      "anterior": { "agendamentos": 50, "realizadas": 40, "faltas": 10, "canceladas": 0, "emAberto": 0, "comparecimento": 80.0, "pacientesAtendidos": 35 },
      "variacao": { "agendamentos": 20.0, "realizadas": 12.5, "faltas": -50.0, "canceladas": null, "comparecimento": 10.0, "pacientesAtendidos": 8.6 }
    }
  ]
}
```

- **Sem dinheiro.** Não há nenhum valor em reais, para ninguém: hoje o recebimento não tem dentista vinculado. Faturamento por dentista depende da Fase 3.
- `agendamentos` = `realizadas + faltas + canceladas + emAberto`. `emAberto` soma agendado, confirmado e em atendimento.
- `comparecimento` = realizadas / (realizadas + faltas) × 100, só com horários que já passaram. `null` sem nenhuma das duas.
- `pacientesAtendidos`: pacientes diferentes com consulta realizada. O total da clínica pode ser menor que a soma dos dentistas, porque o mesmo paciente pode ter passado por dois.
- `dentistas`: todos os ativos, mesmo com zero, e os inativos com agendamento em um dos períodos. Ordem: mais realizadas, depois nome.
- `nome` é `null` e `ativo` é `false` quando o cadastro do dentista não existe mais.
- Com `dentistaId`, `totais`, `anterior` e `variacao` são só daquele dentista.

## 4. GET `/api/relatorios/faturamento`

Parâmetros: `de`, `ate`, `granularidade` (`MES`, padrão, ou `DIA`), `formaPagamento`, `origem` (`MANUAL` ou `ASAAS`), `comparar`, `compDe`, `compAte`.

`formaPagamento`: `DINHEIRO`, `PIX`, `CARTAO_CREDITO`, `CARTAO_DEBITO`, `CONVENIO`, `BOLETO`, `TRANSFERENCIA`.

```json
{
  "modo": "COMPLETO",
  "periodo": { "de": "2026-12-01", "ate": "2026-12-31" },
  "periodoAnterior": null,
  "granularidade": "MES",
  "formaPagamento": null,
  "origem": null,
  "totais": {
    "receitaBruta": 1000.0, "taxas": 12.5, "receitaLiquida": 987.5,
    "recebimentos": 8, "pacientesPagantes": 5, "ticketMedio": 197.5
  },
  "anterior": null,
  "variacao": null,
  "serie": [
    { "chave": "2026-12", "inicio": "2026-12-01", "fim": "2026-12-31", "receitaBruta": 1000.0, "taxas": 12.5, "receitaLiquida": 987.5, "recebimentos": 8 }
  ],
  "porForma": [
    { "forma": "PIX", "receitaBruta": 700.0, "taxas": 12.5, "receitaLiquida": 687.5, "recebimentos": 6, "participacao": 69.62 },
    { "forma": null, "receitaBruta": 300.0, "taxas": 0.0, "receitaLiquida": 300.0, "recebimentos": 2, "participacao": 30.38 }
  ],
  "porOrigem": [
    { "origem": "ASAAS", "receitaBruta": 600.0, "taxas": 12.5, "receitaLiquida": 587.5, "recebimentos": 4, "participacao": 59.49 },
    { "origem": "MANUAL", "receitaBruta": 400.0, "taxas": 0.0, "receitaLiquida": 400.0, "recebimentos": 4, "participacao": 40.51 }
  ],
  "estornos": { "totais": 1, "valorTotais": 200.0, "parciais": 1, "valorParciais": 50.0 }
}
```

- `anterior` tem o mesmo formato de `totais`. `variacao` tem `receitaBruta`, `taxas`, `receitaLiquida`, `recebimentos`, `pacientesPagantes` e `ticketMedio`.
- `ticketMedio` = receita líquida / pacientes pagantes. `null` sem pagantes.
- `porForma` e `porOrigem`: só o que teve recebimento, do maior líquido para o menor. `participacao` é sobre a receita líquida; `null` se ela for zero.
- Forma de cada recebimento: a forma usada; quando ela é nula (baixa manual pelo contrato antigo `?valor=`, que não informa a forma), vale a `formaPrevista` gravada no recebimento, isto é, a forma da conta no momento da baixa. Só nesse caso: a forma informada sempre prevalece. A mesma regra vale para o filtro `formaPagamento` e para os `estornos`. Os dados gravados não mudam.
- `forma: null`: recebimento sem forma e sem forma prevista. Mostre "Não informada".
- `origem: MANUAL` inclui as contas marcadas como pagas na edição e as anteriores ao histórico.
- `estornos` é só informativo: nada dele entra nem sai da receita.
  - `totais` e `valorTotais`: recebimentos estornados por inteiro ou contestados no cartão, pelo dia em que o estorno aconteceu. O sistema não separa um do outro neste relatório.
  - `parciais` e `valorParciais`: devoluções em parte, pelo dia do recebimento (o dia da devolução não é guardado).

**Modo resumido (Start).** `modo: "RESUMIDO"` e estes campos `null`: `porForma`, `porOrigem`, `estornos`, e `receitaBruta` e `taxas` em `totais`, `anterior`, `variacao` e `serie`.
Respondem 403 `FORA_DO_PLANO`: `comparar=CUSTOM`, `granularidade=DIA`, `formaPagamento` e `origem`. `comparar=ANTERIOR` é aceito.

## 5. GET `/api/relatorios/fluxo-caixa`

Parâmetros: `de`, `ate`, `granularidade` (`MES`, padrão, ou `DIA`), `incluirPrevisto` (`true`, padrão, ou `false`).

```json
{
  "periodo": { "de": "2026-12-01", "ate": "2027-01-31" },
  "granularidade": "MES",
  "incluirPrevisto": true,
  "totais": {
    "entradas": 987.5, "saidas": 400.0, "resultado": 587.5,
    "previstoReceber": 500.0, "previstoPagar": 250.0, "resultadoPrevisto": 837.5
  },
  "aCreditarNoCartao": { "valor": 320.0, "quantidade": 2 },
  "serie": [
    { "chave": "2026-12", "inicio": "2026-12-01", "fim": "2026-12-31", "entradas": 987.5, "saidas": 400.0, "resultado": 587.5, "saldoAcumulado": 587.5, "previstoReceber": 200.0, "previstoPagar": 250.0, "saldoProjetado": 537.5 },
    { "chave": "2027-01", "inicio": "2027-01-01", "fim": "2027-01-31", "entradas": 0.0, "saidas": 0.0, "resultado": 0.0, "saldoAcumulado": 587.5, "previstoReceber": 300.0, "previstoPagar": 0.0, "saldoProjetado": 837.5 }
  ]
}
```

- `entradas`: receita líquida. `saidas`: contas a pagar pagas, no dia do pagamento. `resultado` = entradas - saídas.
- `saldoAcumulado` começa em zero no início do período. Não é o saldo do banco.
- `previstoReceber`: saldo em aberto das contas a receber, e `previstoPagar`: valor das contas a pagar em aberto, ambos pelo vencimento dentro do período. Inclui os que já venceram e continuam em aberto.
- `saldoProjetado` = `saldoAcumulado` + previsto a receber - previsto a pagar, acumulados até aquele ponto.
- `resultadoPrevisto` = resultado + previsto a receber - previsto a pagar do período.
- `aCreditarNoCartao`: recebimentos que já contaram nas entradas, mas que o Asaas ainda vai creditar depois de hoje. É a posição de agora na clínica inteira, não só do período.
- Com `incluirPrevisto=false`, vêm `null`: `previstoReceber`, `previstoPagar`, `resultadoPrevisto` e `saldoProjetado`.

## 6. GET `/api/relatorios/dre`

Parâmetros: `de`, `ate`, `comparar`, `compDe`, `compAte`.

Regime de caixa: conta o que entrou e o que saiu no período, não o que venceu. Identifique a tela como "DRE gerencial por regime de caixa".

```json
{
  "regime": "CAIXA",
  "periodo": { "de": "2026-12-01", "ate": "2026-12-31" },
  "periodoAnterior": { "de": "2026-11-01", "ate": "2026-11-30" },
  "atual": {
    "receitaBruta": 1000.0,
    "taxasRecebimento": 12.5,
    "receitaLiquida": 987.5,
    "despesas": [
      { "categoria": "MATERIAL_ODONTOLOGICO", "valor": 100.0, "percentualReceita": 10.13 },
      { "categoria": "EQUIPAMENTO", "valor": 0.0, "percentualReceita": 0.0 },
      { "categoria": "SALARIO", "valor": 300.0, "percentualReceita": 30.38 },
      { "categoria": "COMISSAO", "valor": 0.0, "percentualReceita": 0.0 },
      { "categoria": "ALUGUEL", "valor": 0.0, "percentualReceita": 0.0 },
      { "categoria": "AGUA", "valor": 0.0, "percentualReceita": 0.0 },
      { "categoria": "LUZ", "valor": 0.0, "percentualReceita": 0.0 },
      { "categoria": "INTERNET", "valor": 0.0, "percentualReceita": 0.0 },
      { "categoria": "MANUTENCAO", "valor": 0.0, "percentualReceita": 0.0 },
      { "categoria": "IMPOSTO", "valor": 0.0, "percentualReceita": 0.0 },
      { "categoria": "OUTRO", "valor": 0.0, "percentualReceita": 0.0 }
    ],
    "totalDespesas": 400.0,
    "resultado": 587.5,
    "margem": 59.49
  },
  "anterior": { "...": "mesmo formato de atual" },
  "variacao": { "receitaBruta": 10.0, "taxasRecebimento": null, "receitaLiquida": 8.7, "totalDespesas": -5.0, "resultado": 20.1, "margem": 5.6 },
  "meses": [
    { "chave": "2026-12", "inicio": "2026-12-01", "fim": "2026-12-31", "receitaBruta": 1000.0, "taxasRecebimento": 12.5, "receitaLiquida": 987.5, "totalDespesas": 400.0, "resultado": 587.5, "margem": 59.49 }
  ]
}
```

- `despesas`: sempre as 10 categorias, nesta ordem, mesmo com zero. Conta sem categoria entra em `OUTRO`.
- `resultado` = receita líquida - total de despesas. Pode ser negativo.
- `margem` = resultado / receita líquida × 100. Com receita líquida zero, `margem` e `percentualReceita` vêm `null`: mostre "Não se aplica", nunca 0%.
- `variacao.margem` é em pontos percentuais.
- `receitaLiquida`, `totalDespesas` e `resultado` são iguais a `entradas`, `saidas` e `resultado` do fluxo de caixa no mesmo período.

## 7. GET `/api/relatorios/inadimplencia`

Parâmetros: `ate` (data de corte; padrão hoje, não aceita futuro), `faixa` (`TODAS`, padrão, `ATE_30`, `31_60`, `61_90` ou `MAIS_90`), `pagina` (0 a 10000, padrão 0), `tamanho` (1 a 100, padrão 20).

```json
{
  "modo": "COMPLETO",
  "hoje": "2026-12-17",
  "ate": "2026-12-17",
  "totais": { "valorEmAtraso": 450.0, "titulos": 3, "pacientes": 2 },
  "taxa": { "percentual": 4.5, "valorVencido": 10000.0 },
  "faixas": [
    { "faixa": "ATE_30", "valor": 100.0, "titulos": 1 },
    { "faixa": "31_60", "valor": 0.0, "titulos": 0 },
    { "faixa": "61_90", "valor": 150.0, "titulos": 1 },
    { "faixa": "MAIS_90", "valor": 200.0, "titulos": 1 }
  ],
  "faixa": "TODAS",
  "titulos": {
    "itens": [
      {
        "contaId": "66aa...", "pacienteId": "66bb...", "pacienteNome": "Carlos Lima",
        "parcelaAtual": 2, "numeroParcelas": 5,
        "dataVencimento": "2026-08-10", "diasAtraso": 129, "faixa": "MAIS_90",
        "valorTotal": 300.0, "valorPago": 100.0, "saldo": 200.0
      }
    ],
    "pagina": 0, "tamanho": 20, "totalItens": 3, "totalPaginas": 1
  }
}
```

- Em atraso: conta em aberto, com saldo, vencida antes de hoje e até a data de corte. Conta que vence hoje ainda não está em atraso.
- `saldo` = valor total - valor pago. `diasAtraso` é sempre contado até hoje.
- **A data de corte não reconstrói o passado.** O sistema só guarda a situação atual da conta: com `ate` antigo, uma conta paga depois daquela data não aparece como em atraso.
- `taxa.percentual` = valor em atraso / `valorVencido` × 100. `valorVencido` é o total das contas não canceladas, pagas ou não, vencidas antes de hoje e até `ate`: o mesmo critério do valor em atraso, então uma conta que vence hoje fica fora dos dois. `percentual` é `null` quando `valorVencido` é zero.
- `totais`, `taxa` e `faixas` não mudam com o filtro `faixa`. Só a lista muda.
- `titulos.itens`: do vencimento mais antigo para o mais novo. Página além da última vem com `itens: []`.
- `pacienteNome` é `null` quando o cadastro não existe mais. Mostre o link da ficha só para quem tem a permissão `PACIENTES`.
- `parcelaAtual` e `numeroParcelas` podem ser `null`.

**Modo resumido (Start).** `modo: "RESUMIDO"`, com `taxa` e `faixas` `null`, e `faixa` `null` em cada item. `faixa` diferente de `TODAS` responde 403 `FORA_DO_PLANO`. Totais, lista e `ate` funcionam.

## 8. GET `/api/relatorios/procedimentos`

Parâmetros: `de` e `ate` (regras da seção 1; sem `comparar` nem `granularidade`).

```json
{
  "periodo": { "de": "2026-12-01", "ate": "2026-12-31" },
  "totais": {
    "orcamentos": 40, "valorOrcado": 12000.0,
    "convertidos": 28, "valorConvertido": 9000.0, "taxaConversao": 70.0,
    "concluidos": 18, "valorConcluido": 7000.0, "concluidosSemData": 2, "aprovadosSemAgenda": 3,
    "porStatus": [
      { "status": "ORCADO", "quantidade": 10 },
      { "status": "AGENDADO", "quantidade": 5 },
      { "status": "EM_ANDAMENTO", "quantidade": 3 },
      { "status": "CONCLUIDO", "quantidade": 20 },
      { "status": "CANCELADO", "quantidade": 2 }
    ]
  },
  "procedimentos": [
    {
      "procedimento": "RESTAURACAO_RESINA",
      "orcamentos": 12, "valorOrcado": 3600.0,
      "convertidos": 10, "valorConvertido": 3000.0, "taxaConversao": 83.33,
      "concluidos": 7, "valorConcluido": 2100.0
    }
  ]
}
```

- **Usa o status atual.** O sistema não guarda o histórico de mudança de status: um orçamento de janeiro concluído em março aparece como concluído também no relatório de janeiro.
- `orcamentos`: procedimentos cadastrados no período (data de cadastro, no dia de São Paulo), em qualquer status, **mais** os itens não aprovados de orçamentos enviados no período (data do envio). Procedimento apagado não aparece.
- Dos orçamentos ficam fora: rascunhos; orçamentos com sucessor enviado (versão nova ou cópia), inclusive os recusados; itens aprovados, que já são procedimentos; e itens que vieram de um procedimento "Orçado" (`procedimentoOrigemId`), que já contam como procedimento. O item não aprovado entra pelo valor líquido (com o desconto), no grupo `ORCADO`. Assim, uma recusa seguida de nova versão conta uma só vez, pela nova.
- O procedimento criado pela aprovação de um orçamento tem como data de cadastro a do envio: um orçamento enviado em novembro e aprovado em dezembro conta em novembro.
- `valorOrcado`: soma do valor desses procedimentos, inclusive os cancelados. Sem valor (paciente de convênio) conta como zero, mas entra na quantidade.
- `convertidos` e `valorConvertido`: entre os orçamentos do período, os que estão hoje em `AGENDADO`, `EM_ANDAMENTO` ou `CONCLUIDO`, mais os `ORCADO` aprovados em orçamento (`aprovadoEm`).
- `aprovadosSemAgenda` (só em `totais`): os `ORCADO` aprovados, contados em `convertidos` e ainda sem consulta.
- `taxaConversao` = `convertidos` / `orcamentos` × 100. `null` sem orçamentos.
- `concluidos` e `valorConcluido`: procedimentos em `CONCLUIDO` com `dataRealizacao` no período, cadastrados em qualquer data. Por isso não são um pedaço de `orcamentos`.
- `concluidosSemData`: orçamentos do período em `CONCLUIDO` sem `dataRealizacao`. Não entram em `concluidos`; mostre como aviso.
- `porStatus`: os 5 status, sempre nesta ordem, com zero quando não há. Soma igual a `orcamentos`.
- Procedimento sem status conta como `ORCADO`.
- `procedimentos`: um item por procedimento com orçamento ou conclusão no período, por `orcamentos` (maior primeiro), depois `valorOrcado`, `concluidos` e `valorConcluido`. A lista é completa (um item por tipo de procedimento), sem paginação: a tela pode reordenar. `procedimento` `null` = sem tipo informado ("Não informado").
- Sem paciente, dente ou observação: só o tipo do procedimento, somado.

## 9. GET `/api/relatorios/retencao`

Parâmetros: `de` e `ate` (seção 1), `semConsultaHa` (`6`, padrão, ou `12`, em meses), `pagina` (0 a 10000, padrão 0), `tamanho` (1 a 100, padrão 20).

```json
{
  "periodo": { "de": "2026-12-01", "ate": "2026-12-31" },
  "hoje": "2026-12-18",
  "semConsultaHa": 6,
  "semConsultaDesde": "2026-06-18",
  "totais": { "pacientesAtendidos": 120, "consultasRealizadas": 180, "pacientesComRetorno": 45, "taxaRetorno": 37.5 },
  "inativos": {
    "itens": [
      { "pacienteId": "66bb...", "pacienteNome": "Carlos Lima", "ultimaConsulta": "2026-06-10", "diasSemConsulta": 191, "consultasRealizadas": 4 }
    ],
    "pagina": 0, "tamanho": 20, "totalItens": 37, "totalPaginas": 2
  }
}
```

- `pacientesAtendidos`: pacientes distintos com agendamento `REALIZADO` no período (dia e hora do agendamento).
- `consultasRealizadas`: agendamentos `REALIZADO` no período. Agendamento sem paciente não entra em nenhum número.
- `pacientesComRetorno`: pacientes com 2 ou mais consultas realizadas dentro do período. `taxaRetorno` = `pacientesComRetorno` / `pacientesAtendidos` × 100; `null` sem atendidos.
- **A lista `inativos` não depende do período.** Entram os pacientes cuja última consulta realizada é anterior a `semConsultaDesde` (hoje menos `semConsultaHa` meses). Quem teve consulta exatamente em `semConsultaDesde` ainda não entra.
- Ficam fora da lista: paciente sem nenhuma consulta realizada, paciente inativado e paciente que já tem agendamento `AGENDADO`, `CONFIRMADO` ou `EM_ATENDIMENTO` de hoje em diante (já voltou à agenda).
- Ordem: última consulta mais recente primeiro (quem acabou de passar do prazo vem antes), depois `pacienteId`.
- `consultasRealizadas` do item: todas as realizadas do paciente, em qualquer data. `diasSemConsulta` é contado até hoje.
- `pacienteNome` é `null` quando o cadastro não existe mais. Sem telefone nem e-mail: o contato fica na ficha do paciente (quem vê este relatório tem `PACIENTES`).

## 10. GET `/api/relatorios/origem-pacientes`

Parâmetros: `de` e `ate` (seção 1).

```json
{
  "periodo": { "de": "2026-12-01", "ate": "2026-12-31" },
  "receitaVisivel": true,
  "totais": { "novosPacientes": 20, "pacientesPagantes": 64, "receitaLiquida": 15840.5, "receitaLiquidaNovos": 3120.0 },
  "canais": [
    { "canal": "INDICACAO", "novosPacientes": 8, "participacaoNovos": 40.0, "pacientesPagantes": 30, "receitaLiquida": 8000.0, "receitaLiquidaNovos": 1500.0, "participacaoReceita": 50.5 },
    { "canal": "INSTAGRAM", "novosPacientes": 6, "participacaoNovos": 30.0, "pacientesPagantes": 10, "receitaLiquida": 2000.0, "receitaLiquidaNovos": 900.0, "participacaoReceita": 12.63 },
    { "canal": "GOOGLE", "novosPacientes": 3, "participacaoNovos": 15.0, "pacientesPagantes": 5, "receitaLiquida": 840.5, "receitaLiquidaNovos": 720.0, "participacaoReceita": 5.31 },
    { "canal": "OUTRO", "novosPacientes": 1, "participacaoNovos": 5.0, "pacientesPagantes": 4, "receitaLiquida": 1000.0, "receitaLiquidaNovos": 0.0, "participacaoReceita": 6.31 },
    { "canal": "NAO_INFORMADO", "novosPacientes": 2, "participacaoNovos": 10.0, "pacientesPagantes": 15, "receitaLiquida": 4000.0, "receitaLiquidaNovos": 0.0, "participacaoReceita": 25.25 }
  ]
}
```

- `canais`: sempre os 5, nesta ordem. `NAO_INFORMADO` = paciente sem "Como conheceu" preenchido.
- `novosPacientes`: pacientes cadastrados no período (data de cadastro, no dia de São Paulo), sem os inativados. `participacaoNovos` é sobre o total de novos; `null` sem novos.
- `receitaLiquida`: o que entrou no período (regra do dinheiro recebido da seção 1) de **todos** os pacientes do canal, cadastrados em qualquer data, inclusive os inativados. A soma dos canais é igual à `receitaLiquida` do faturamento do mesmo período. Conta sem paciente ou com cadastro que não existe mais entra em `NAO_INFORMADO`.
- `receitaLiquidaNovos`: o pedaço da `receitaLiquida` que veio dos novos pacientes do período.
- `pacientesPagantes`: pacientes distintos com dinheiro recebido no período. `participacaoReceita` é sobre a receita líquida do período; `null` quando ela é zero.
- **Quem tem `PACIENTES` mas não tem `AUDITORIA_FINANCEIRA`** recebe `receitaVisivel: false` e `pacientesPagantes`, `receitaLiquida`, `receitaLiquidaNovos` e `participacaoReceita` `null`, nos totais e em cada canal. A contagem de novos pacientes vem igual.

## 11. GET `/api/relatorios/estoque`

Sem parâmetros: é a foto de hoje.

```json
{
  "hoje": "2026-12-18",
  "totais": { "itens": 85, "valorImobilizado": 23450.9, "abaixoDoMinimo": 6, "vencidos": 2, "aVencerEm90Dias": 7 },
  "porCategoria": [
    { "categoria": "DESCARTAVEL", "itens": 20, "valorImobilizado": 1800.0, "participacao": 7.68 }
  ],
  "validade": [
    { "faixa": "VENCIDO", "itens": 2, "valorImobilizado": 120.0 },
    { "faixa": "ATE_30", "itens": 3, "valorImobilizado": 450.0 },
    { "faixa": "31_60", "itens": 1, "valorImobilizado": 80.0 },
    { "faixa": "61_90", "itens": 3, "valorImobilizado": 600.0 }
  ],
  "abaixoDoMinimo": {
    "itens": [
      { "id": "66cc...", "nomeMaterial": "Luva M", "categoria": "EPI", "quantidadeAtual": 2, "quantidadeMinima": 10, "unidadeMedida": "caixa", "dataValidade": "2027-05-01", "diasParaVencer": 134, "valorImobilizado": 60.0 }
    ],
    "total": 6
  },
  "validadeProxima": { "itens": [], "total": 9 }
}
```

- `valorImobilizado` de um item = `quantidadeAtual` × `valorCompra` (o valor de compra é por unidade). O valor de compra é arredondado a centavos pela forma decimal, meio para cima, antes da multiplicação (1,005 vira 1,01; 3 unidades dão 3,03). Quantidade negativa ou nula e valor nulo ou negativo contam como zero. Item vencido continua no valor imobilizado.
- `porCategoria`: as 9 categorias, sempre na ordem do cadastro de estoque, com zero quando não há. Item sem categoria entra em `OUTRO`. `participacao` é sobre o valor imobilizado total; `null` quando ele é zero.
- Abaixo do mínimo: `quantidadeAtual` menor ou igual a `quantidadeMinima` (nulos contam como zero), a mesma regra do Dashboard e das notificações.
- `validade`: as 4 faixas, sempre nesta ordem, sem sobreposição. `VENCIDO` = validade antes de hoje; `ATE_30` = de hoje até hoje + 30 dias; `31_60` e `61_90` seguem. Item sem validade não entra. `totais.aVencerEm90Dias` = `ATE_30` + `31_60` + `61_90`.
- `diasParaVencer`: dias de hoje até a validade, negativo quando já venceu; `null` sem validade.
- `abaixoDoMinimo.itens`: até 200 itens, da menor proporção `quantidadeAtual ÷ quantidadeMinima` para a maior (quantidade atual nula conta zero; negativa fica negativa e vem antes). Item sem mínimo (zero ou nulo) tem proporção zero: ele só entra na lista com estoque zerado ou negativo e empata com os zerados que têm mínimo. `validadeProxima.itens`: vencidos e a vencer em até 90 dias, até 200, da validade mais antiga para a mais nova. Nos dois, o empate é pelo nome em ordem alfabética do português, sem diferenciar maiúsculas nem acentos (item sem nome por último), e depois pelo `id`. `total` é sempre a contagem completa.

## 12. Clínica sem dados

Sempre 200. Totais com zero, `ticketMedio`, `comparecimento`, `margem`, `participacao` e `percentual` com `null`, listas `porForma`, `porOrigem` e `itens` vazias, séries com todos os pontos zerados e `despesas` e `faixas` completas com zero.

Fase 2: `porStatus`, `canais`, `porCategoria` e `validade` vêm completos com zero; `procedimentos` e as listas de itens vêm vazias; `taxaConversao`, `taxaRetorno` e as participações vêm `null`.

## 13. Desempenho e pendências

- `anosDisponiveis` do faturamento (Produtividade): o primeiro e o último ano com recebimento saem da ponta do índice `(clinicaId, recebimentos.data)`, conferidos pela regra do caixa só no ano da ponta. Medição local com 50 mil contas da clínica (e 50 mil de outra): de cerca de 220 ms para 24 ms. Se o ano da ponta só tiver estornos ou valores zerados, o restante é agregado como antes (cerca de 215 ms), sem mudar o resultado.
- Índices `contas_receber_clinica_recebimentos_estorno (clinicaId, recebimentos.estornadoEm)` e `contas_receber_clinica_recebimentos_credito (clinicaId, recebimentos.creditoPrevistoEm)`: estornos do período e valor a creditar no cartão caíram de cerca de 60 ms para 1 a 2 ms na mesma carga, com cerca de 1,5 MB de índice a cada 100 mil contas. Índice parcial (só recebimentos com a data preenchida) foi medido e o Mongo não o usa nessas consultas.
- Pendência, sem índice por enquanto: a retenção filtra agendamentos por `status` e `dataHoraInicio` sem índice que comece por `(clinicaId, status)`, e a lista de pacientes inativados lê `pacientes` por `(clinicaId, ativo)`. Os dois usam o índice que começa por `clinicaId`. Criar índice só se a medição com volume real justificar.

---

# Fase 3: comissões de dentistas parceiros e faturamento por dentista

## 14. Visão geral e rotas

Todas em `/api/relatorios`, com `AUDITORIA_FINANCEIRA`. No Start, 403 `FORA_DO_PLANO`; Pro, Master, teste grátis e cortesia liberados. Quem altera configuração de comissão precisa, além disso, ser **proprietário ou sócio** (papel `PROPRIETARIO` ou `SOCIO`); os outros recebem 403 com `mensagem`: "Somente o proprietário ou um sócio pode alterar as comissões.".

| Método e rota | O que faz | Quem |
|---|---|---|
| `GET /comissoes` | apuração do período por dentista, com o que falta fechar e os ajustes pendentes | `AUDITORIA_FINANCEIRA` |
| `POST /comissoes/fechamentos` | fecha a comissão de um dentista (congela itens e ajustes) | `AUDITORIA_FINANCEIRA` |
| `GET /comissoes/fechamentos` | lista paginada de fechamentos | `AUDITORIA_FINANCEIRA` |
| `GET /comissoes/fechamentos/{id}` | um fechamento com itens e ajustes | `AUDITORIA_FINANCEIRA` |
| `POST /comissoes/fechamentos/{id}/pagar` | marca como pago e lança a conta a pagar do repasse | `AUDITORIA_FINANCEIRA` |
| `POST /comissoes/fechamentos/{id}/cancelar` | cancela um fechamento ainda não pago | `AUDITORIA_FINANCEIRA` |
| `GET /comissoes/configuracao` | base da clínica e percentual padrão de cada dentista | `AUDITORIA_FINANCEIRA` |
| `PUT /comissoes/configuracao` | muda a base da clínica | proprietário ou sócio |
| `PUT /comissoes/dentistas/{dentistaId}` | muda o percentual padrão de um dentista | proprietário ou sócio |
| `GET /comissoes/procedimentos/{id}` | dentista e percentual aplicado de um procedimento | `AUDITORIA_FINANCEIRA` |
| `PUT /comissoes/procedimentos/{id}` | muda o percentual aplicado de um procedimento | proprietário ou sócio |
| `GET /dentistas/faturamento` | faturamento, produção, comissão e margem por dentista | `AUDITORIA_FINANCEIRA` |

Dentista, procedimento ou fechamento de outra clínica (ou inexistente): 404 (`"Dentista não encontrado."`, `"Procedimento não encontrado."`, `"Fechamento não encontrado."`).

## 15. Mudanças de cadastro (compatíveis com os dados antigos)

Nada é migrado. Todo campo novo é opcional; registro antigo sem ele continua valendo.

**Dentista.** Novo `percentualComissaoPadrao` (0 a 100, até 2 casas; nulo = sem comissão configurada). Ele **não** aparece em `/api/dentistas` (nem na leitura, nem na gravação: quem tem só `DENTISTAS` não vê nem muda comissão). Lê-se e muda-se pelas rotas `/comissoes/configuracao` e `/comissoes/dentistas/{id}`.

**Clínica.** Nova `baseComissao`: `RECEBIDO_LIQUIDO` (padrão, também quando nula), `RECEBIDO_BRUTO` ou `PRODUZIDO`.

**Procedimento** (`/api/procedimentos`):
- novo `dentistaId` (leitura e gravação). Procedimento criado pelo agendamento nasce com o dentista do agendamento. Na criação e na edição pode ser informado; na edição, ausente mantém o atual e texto vazio desvincula. Dentista de outra clínica ou inexistente: 400 `"Dentista não encontrado."` (a mesma regra dos outros vínculos no corpo dos cadastros).
- novo `percentualComissaoAplicado`: retrato do percentual padrão do dentista no momento em que o procedimento ganhou (ou trocou de) dentista. **Não** aparece em `/api/procedimentos` (quem tem `PROCEDIMENTOS` não vê comissão); lê-se e muda-se por `/comissoes/procedimentos/{id}`. Mudar o percentual padrão do dentista depois não reescreve procedimentos já lançados.
- trocar o dentista ou o percentual de um procedimento leva a troca para as contas a receber dele (as que têm `procedimentoId` igual). O que já entrou em fechamento não muda (seção 18).

**Conta a receber** (`/api/contas-receber`):
- novo `dentistaId` (leitura e gravação) e novo `percentualComissaoAplicado` (só leitura). As parcelas geradas pelo procedimento herdam os dois. Na criação manual, `dentistaId` é opcional (de outra clínica: 400 `"Dentista não encontrado."`); sem ele e com `procedimentoId`, herda os do procedimento. Na edição, ausente mantém, texto vazio desvincula, e trocar o dentista refaz o retrato do percentual.
- contas antigas sem dentista ficam no grupo "Sem dentista vinculado" (`dentistaId` `null` nas respostas), sem comissão.

**Conta a pagar.** Nova categoria `COMISSAO` (rótulo: "Comissões e diárias de dentistas"; a chave não muda), usada pelo repasse (seção 19). Ela aparece também nas despesas do DRE.

**Percentual efetivo de um item.** `percentualComissaoAplicado` da conta (ou do procedimento, na base `PRODUZIDO`); se nulo, o percentual padrão atual do dentista; se também nulo ou zero, o item não tem comissão (aparece na base, mas não entra em fechamento).

## 16. Base de cálculo e itens

Comissão de um item = base do item × percentual efetivo ÷ 100, arredondada a centavos (meio para cima) **item a item**. Os totais são a soma dos itens.

| `baseComissao` | Item | Base do item | Data do item |
|---|---|---|---|
| `RECEBIDO_LIQUIDO` | cada recebimento não estornado de conta com dentista | `valorLiquido`, ou `valor` enquanto o Asaas não informar a taxa (a regra do caixa) | dia do recebimento |
| `RECEBIDO_BRUTO` | o mesmo | `valor` (já sem devolução parcial) | dia do recebimento |
| `PRODUZIDO` | cada procedimento `CONCLUIDO` com dentista | `valor` do procedimento | `dataRealizacao` |

- Nas bases de recebido, conta paga antes de existir o histórico entra como um item (tipo `RECEBIMENTO_LEGADO`) no dia do pagamento, pelo valor que sobra fora do histórico, como no caixa.
- Recebimento da disputa de chargeback ganha é um recebimento novo: entra como item normal no dia em que a disputa foi ganha, com `disputaGanha: true`. É o crédito que compensa o ajuste negativo do chargeback.
- Trocar a base não paga o mesmo atendimento duas vezes: na base de recebido, recebimentos de conta cujo procedimento já entrou em fechamento pela base `PRODUZIDO` ficam de fora; na base `PRODUZIDO`, procedimento com algum recebimento de conta dele já fechado fica de fora. Entre `RECEBIDO_LIQUIDO` e `RECEBIDO_BRUTO` o item é o mesmo recebimento, que só entra uma vez.
- Trocar o dentista de uma conta ou de um procedimento depois que o item entrou em fechamento não move a comissão já fechada.

## 17. `GET /api/relatorios/comissoes`

Parâmetros: `de` e `ate` (regras da seção 1, teto de 731 dias; sem os dois, mês atual) e `dentistaId` (opcional; de outra clínica, 404). Com `dentistaId`, a resposta traz também os itens que faltam fechar no período e os ajustes pendentes dele.

```json
{
  "periodo": { "de": "2026-12-01", "ate": "2026-12-31" },
  "base": "RECEBIDO_LIQUIDO",
  "dentistas": [
    {
      "dentistaId": "66aa...", "nome": "Dra. Ana Lima", "ativo": true, "percentualPadrao": 40.0,
      "valorBase": 12000.0, "comissaoGerada": 4800.0, "jaFechada": 3000.0,
      "aFechar": 1800.0, "itensAFechar": 12, "semPercentual": 0,
      "ajustesPendentes": -120.0, "totalAFechar": 1680.0
    }
  ],
  "semDentista": { "valorBase": 950.0, "itens": 7 },
  "totais": { "valorBase": 12950.0, "comissaoGerada": 4800.0, "jaFechada": 3000.0, "aFechar": 1800.0, "ajustesPendentes": -120.0, "totalAFechar": 1680.0 },
  "itens": null,
  "ajustes": null
}
```

- `dentistas`: todo dentista com algum item no período ou com ajuste pendente, em ordem de `comissaoGerada` (maior primeiro) e depois pelo nome em pt-BR. Dentista desativado continua aparecendo (`ativo: false`).
- `valorBase` e `comissaoGerada`: todos os itens do dentista no período, fechados ou não. `jaFechada`: a parte deles que já está em fechamento ativo (`FECHADO` ou `PAGO`). `aFechar` e `itensAFechar`: o que falta fechar no período (só itens com comissão). `semPercentual`: itens do período sem percentual efetivo.
- `ajustesPendentes`: soma dos ajustes ainda não incluídos em fechamento, de **qualquer** período (seção 18). `totalAFechar` = `aFechar` + `ajustesPendentes`.
- `semDentista`: itens do período sem dentista vinculado (recebimentos de contas sem `dentistaId`, ou procedimentos sem dentista na base `PRODUZIDO`).
- `itens` e `ajustes`: `null` sem `dentistaId`. Com ele, `itens` traz até 1000 itens a fechar do período, do mais antigo para o mais novo, e `ajustes` todos os pendentes. Formato de cada um na seção 20.

## 18. Estorno, chargeback e ajustes automáticos

Um fechamento `FECHADO` ou `PAGO` **nunca é alterado**. O que muda depois vira um **ajuste**, que entra no próximo fechamento do dentista.

- **Antes do fechamento:** o recebimento estornado ou contestado simplesmente deixa de ser item; a devolução parcial e a taxa do Asaas mudam a base do item. Nada a ajustar.
- **Depois do fechamento:** a comissão devida por um item é recalculada pelo estado atual (com o percentual e o tipo de base congelados no item). A diferença para o que já foi lançado (item mais ajustes anteriores) vira um ajuste, negativo ou positivo, com `motivo`:
  - `ESTORNO`: recebimento estornado ou contestado no cartão (chargeback);
  - `VALOR_ALTERADO`: devolução parcial, taxa do Asaas que chegou depois, ou valor do procedimento mudado (base `PRODUZIDO`);
  - `EXCLUIDO`: a conta a receber (ou o procedimento) foi apagada; hoje é o único "estorno manual" do sistema, já que recebimento manual não tem estorno próprio;
  - `PROCEDIMENTO_ALTERADO`: procedimento que deixou de estar `CONCLUIDO` (base `PRODUZIDO`).
- **Quando o ajuste nasce:** na hora, pelo webhook do Asaas (estorno, chargeback, devolução parcial e taxa) e pela exclusão da conta ou do procedimento. Como proteção, o fechamento de um dentista confere de novo todos os itens dele já fechados antes de congelar, e gera o que faltar. Rodar a conferência duas vezes não duplica nada.
- **Disputa ganha:** o Asaas devolve o dinheiro como um recebimento novo, que entra como item com `disputaGanha: true` (seção 16), compensando o ajuste do chargeback.
- O ajuste fica pendente até entrar num fechamento; aparece em `ajustesPendentes` e na lista `ajustes` da seção 17.

## 19. Fechamentos

### `POST /api/relatorios/comissoes/fechamentos`

Corpo: `{ "dentistaId": "66aa...", "de": "2026-12-01", "ate": "2026-12-31" }`, as datas obrigatórias, `ate` até hoje, teto de 731 dias. Responde 201 com o fechamento completo (formato abaixo), já `FECHADO`.

Entra no fechamento: todo item do dentista com data no período, com comissão e ainda não fechado, e **todos** os ajustes pendentes dele (de qualquer período). A base e os percentuais ficam congelados em cada item.

| Status | Quando | `mensagem` |
|---|---|---|
| 400 | nada a fechar | "Não há comissão a fechar para este dentista no período." |
| 400 | total negativo (ajustes maiores que as comissões) | "O total do fechamento ficaria negativo. Os ajustes continuam pendentes para um próximo fechamento." |
| 400 | datas | as da seção 2, em `de` e `ate`; `ate` no futuro: "A data final não pode ser posterior à data atual." |
| 404 | dentista de outra clínica | "Dentista não encontrado." |
| 409 | outro fechamento do mesmo item gravado ao mesmo tempo | "Outro fechamento foi registrado simultaneamente. Atualize a página e confira os valores antes de fechar novamente." |

Trava de idempotência: um item (um recebimento, um resíduo de conta antiga ou um procedimento) só pode estar em **um** fechamento ativo, garantido por índice único no banco. Dois pedidos iguais ao mesmo tempo (duplo clique) geram um fechamento e um 409 (ou um 400 de nada a fechar).

### Fechamento (resposta de criar, buscar, pagar e cancelar)

```json
{
  "id": "6700...",
  "dentistaId": "66aa...", "dentistaNome": "Dra. Ana Lima",
  "periodoInicio": "2026-12-01", "periodoFim": "2026-12-31",
  "base": "RECEBIDO_LIQUIDO",
  "valorBase": 4500.0, "valorComissaoBruta": 1800.0, "valorAjustes": -120.0, "valorFinal": 1680.0,
  "quantidadeItens": 12, "quantidadeAjustes": 1,
  "status": "FECHADO",
  "fechadoEm": "2026-12-31T18:00:00", "fechadoPorNome": "Carla Souza",
  "pagoEm": null, "pagoPorNome": null, "dataPagamento": null, "contaPagarId": null,
  "canceladoEm": null, "canceladoPorNome": null,
  "versao": 0,
  "itens": [ ],
  "ajustes": [ ]
}
```

`itens` e `ajustes` só vêm em `GET /fechamentos/{id}` e nas respostas de criar, pagar e cancelar; na listagem vêm `null`. Datas e horas no horário de Brasília.

### `GET /api/relatorios/comissoes/fechamentos`

Parâmetros: `dentistaId` (opcional), `status` (`FECHADO`, `PAGO` ou `CANCELADO`, opcional), `pagina` (0 a 10000) e `tamanho` (1 a 100, padrão 20). Do mais recente para o mais antigo. Resposta: `{ "itens": [fechamento sem itens], "pagina": 0, "tamanho": 20, "total": 37 }`.

### `POST /api/relatorios/comissoes/fechamentos/{id}/pagar`

Corpo opcional: `{ "dataPagamento": "2026-12-31", "gerarContaPagar": true }`. `dataPagamento` padrão hoje, não pode ser futura; `gerarContaPagar` padrão `true`.

- Status vai a `PAGO`. Com `gerarContaPagar` e `valorFinal` maior que zero, lança uma conta a pagar **já paga**: categoria `COMISSAO`, fornecedor = nome do dentista, descrição "Comissões de Dra. Ana Lima: 01/12/2026 a 31/12/2026" (antes da etapa 1 da remuneração, "Comissão de ..."), valor = `valorFinal`, vencimento e pagamento = `dataPagamento`. O id vai em `contaPagarId`. Com `valorFinal` zero, nenhuma conta é lançada.
- 409 "Este fechamento já foi pago." ou "Este fechamento foi cancelado."; 409 "O fechamento foi alterado simultaneamente. Atualize a página." quando dois pedidos chegam juntos (controle de versão). Só um deles lança a conta a pagar.

### `POST /api/relatorios/comissoes/fechamentos/{id}/cancelar`

Só para `FECHADO` (pago não se cancela: o repasse já saiu). Só o fechamento ativo mais recente do dentista pode ser cancelado, e só se nenhum ajuste posterior se refere aos itens dele. Os itens voltam a ficar a fechar e os ajustes que ele tinha voltam a ficar pendentes. O registro fica, com status `CANCELADO`.

409: "Este fechamento já foi pago.", "Este fechamento já foi cancelado.", "Apenas o fechamento mais recente do dentista pode ser cancelado.", "Fechamento com ajustes vinculados aos seus itens. Cancelamento não permitido.".

## 20. Item e ajuste

```json
{
  "chave": "r:6701...:9b1c...", "tipo": "RECEBIMENTO",
  "contaReceberId": "6701...", "recebimentoId": "9b1c...", "procedimentoId": "6650...",
  "pacienteId": "6600...", "pacienteNome": "Maria Souza",
  "data": "2026-12-05", "valorBase": 300.0, "percentual": 40.0, "valorComissao": 120.0,
  "baseCalculo": "RECEBIDO_LIQUIDO", "disputaGanha": false
}
```

- `tipo`: `RECEBIMENTO`, `RECEBIMENTO_LEGADO` (conta paga antes do histórico; `recebimentoId` nulo) ou `PROCEDIMENTO` (base `PRODUZIDO`; `contaReceberId` e `recebimentoId` nulos).
- `chave`: identificador estável do item (não exibir).
- Sem descrição da conta, CPF ou dado clínico.

```json
{
  "chave": "r:6701...:9b1c...#1", "itemChave": "r:6701...:9b1c...",
  "fechamentoOrigemId": "66ff...", "motivo": "ESTORNO",
  "contaReceberId": "6701...", "recebimentoId": "9b1c...", "procedimentoId": null,
  "pacienteId": "6600...", "pacienteNome": "Maria Souza",
  "valorBaseAnterior": 300.0, "valorBaseAtual": 0.0, "percentual": 40.0, "valor": -120.0,
  "criadoEm": "2027-01-08T10:15:00"
}
```

`fechamentoOrigemId`: o fechamento em que o item entrou. `valor` negativo desconta, positivo acrescenta.

## 21. Configuração

### `GET /api/relatorios/comissoes/configuracao`

```json
{
  "baseComissao": "RECEBIDO_LIQUIDO",
  "podeEditar": true,
  "dentistas": [ { "dentistaId": "66aa...", "nome": "Dra. Ana Lima", "ativo": true, "percentualComissaoPadrao": 40.0 } ]
}
```

`podeEditar`: se o usuário é proprietário ou sócio. `dentistas`: todos os da clínica, ativos primeiro, depois pelo nome.

### `PUT /api/relatorios/comissoes/configuracao`

Corpo `{ "baseComissao": "RECEBIDO_BRUTO" }`. Vale para os itens ainda não fechados. 400 `baseComissao`: "Valor inválido. Use um de: RECEBIDO_LIQUIDO, RECEBIDO_BRUTO, PRODUZIDO.". Responde como o `GET`.

### `PUT /api/relatorios/comissoes/dentistas/{dentistaId}`

Corpo `{ "percentualComissaoPadrao": 40 }` (0 a 100, até 2 casas; `null` remove). 400 `percentualComissaoPadrao`: "Informe um percentual de 0 a 100, com até 2 casas decimais.". Vale para os procedimentos e contas que ganharem dentista daqui em diante e para os itens sem percentual retratado. Responde `{ "dentistaId", "nome", "ativo", "percentualComissaoPadrao" }`.

### `GET` e `PUT /api/relatorios/comissoes/procedimentos/{id}`

`GET` responde `{ "procedimentoId", "dentistaId", "dentistaNome", "percentualComissaoAplicado", "percentualPadraoDoDentista" }`. `PUT` com `{ "percentualComissaoAplicado": 35 }` (mesma validação; `null` volta a usar o padrão do dentista) muda o procedimento e as contas a receber dele, e responde como o `GET`. Procedimento sem dentista: 400 `percentualComissaoAplicado`: "Vincule um dentista ao procedimento antes de definir a comissão.".

## 22. `GET /api/relatorios/dentistas/faturamento`

Parâmetros: `de` e `ate` (seção 1, teto de 731 dias). Sem comparação.

```json
{
  "periodo": { "de": "2026-12-01", "ate": "2026-12-31" },
  "base": "RECEBIDO_LIQUIDO",
  "dentistas": [
    {
      "dentistaId": "66aa...", "nome": "Dra. Ana Lima", "ativo": true,
      "receitaBruta": 12400.0, "taxas": 400.0, "receitaLiquida": 12000.0, "participacao": 61.5,
      "recebimentos": 48, "pacientesPagantes": 30, "ticketMedio": 400.0,
      "procedimentosConcluidos": 41, "valorProduzido": 15200.0,
      "comissao": 4800.0, "margemAposComissao": 7200.0
    }
  ],
  "semDentista": { "receitaBruta": 7500.0, "taxas": 0.0, "receitaLiquida": 7500.0, "participacao": 38.5, "recebimentos": 20, "pacientesPagantes": 15, "ticketMedio": 500.0, "procedimentosConcluidos": 3, "valorProduzido": 900.0 },
  "totais": { "receitaBruta": 19900.0, "taxas": 400.0, "receitaLiquida": 19500.0, "recebimentos": 68, "pacientesPagantes": 44, "ticketMedio": 443.18, "procedimentosConcluidos": 44, "valorProduzido": 16100.0, "comissao": 4800.0, "margemAposComissao": 14700.0 }
}
```

- Receita pela regra do dinheiro recebido (seção 1), atribuída pelo `dentistaId` da conta. `totais.receitaLiquida` é igual à `receitaLiquida` de `/faturamento` no mesmo período, ao centavo.
- `pacientesPagantes`: pacientes distintos com recebimento no período naquele dentista (o mesmo paciente pode contar em dois dentistas; em `totais` conta uma vez). `ticketMedio` = `receitaLiquida` ÷ `pacientesPagantes`, `null` sem pagantes.
- `procedimentosConcluidos` e `valorProduzido`: procedimentos `CONCLUIDO` com `dataRealizacao` no período, pelo `dentistaId` do procedimento.
- `comissao`: a comissão gerada no período pela base da clínica (a mesma `comissaoGerada` da seção 17). `margemAposComissao` = `receitaLiquida` − `comissao`.
- `participacao`: parte da `receitaLiquida` total, `null` quando o total é zero.
- `dentistas`: quem teve receita, produção ou comissão no período, por `receitaLiquida` (maior primeiro) e depois pelo nome em pt-BR. `semDentista` sempre presente (zerado quando não há).

## 23. Índices da Fase 3

- `contas_receber (clinicaId, dentistaId, recebimentos.data)`;
- `procedimentos (clinicaId, dentistaId, status, dataRealizacao)`;
- `fechamentos_comissao`: único `(clinicaId, itens.chave)` só nos fechamentos ativos (a trava da seção 19), `(clinicaId, itens.contaReceberId)`, `(clinicaId, dentistaId, fechadoEm)`;
- `fechamentos_comissao`, também: único `(clinicaId, ajustes.chave)` só nos fechamentos ativos com ajustes (um ajuste em um fechamento só), `(clinicaId, itens.procedimentoId)` (a trava entre bases) e `(clinicaId, itens.data)` (o que já foi fechado no período);
- `ajustes_comissao`: único `(clinicaId, chave)`, `(clinicaId, dentistaId, fechamentoId)`, `(clinicaId, itemChave)` e `(clinicaId, fechamentoOrigemId)`;
- `contas_receber (clinicaId, dentistaId, recebimentos.data)` e `procedimentos (clinicaId, dentistaId, status, dataRealizacao)` entram na lista de `RelatorioIndices` (14 no total).

Todos criados na subida, sem apagar nem alterar índice existente.

## 24. Decisões da implementação (Fase 3)

- **Erros de campo** seguem a seção 2: `{"mensagem": {"campo": "texto"}}`. Período acima de 731 dias, em `ate`: "O período máximo é de 731 dias. Selecione um período menor." (vale para `/comissoes`, `/comissoes/fechamentos` e `/dentistas/faturamento`). Fechamento sem `dentistaId`: "Informe o dentista." em `dentistaId`. `dataPagamento` futura: "A data do pagamento não pode ser depois de hoje." em `dataPagamento`; formato errado: "Data inválida. Use o formato AAAA-MM-DD.". `PUT /comissoes/configuracao` sem `baseComissao`: a mesma mensagem de valor inválido.
- **Valores fechados são congelados também na apuração.** Em `GET /comissoes`, o item que já está num fechamento ativo conta pelo valor do fechamento e para o dentista do fechamento (não para o dentista atual da conta), na data em que foi fechado. Por isso `comissaoGerada` = `jaFechada` + `aFechar` sempre; o que mudou depois aparece em `ajustesPendentes`.
- Item com percentual, mas cuja comissão arredonda para zero (ex.: R$ 0,01 a 40%), soma na base e não entra em fechamento. `semPercentual` conta só os sem percentual (nulo ou zero).
- Os itens que a trava entre bases tira (seção 16) ficam fora da apuração inteira, inclusive de `valorBase`.
- Fechamento com total exatamente zero (ajustes que se anulam com itens) é aceito; só o negativo é recusado.
- **Conciliação:** além do aviso imediato (estorno, chargeback, devolução parcial e taxa pelo webhook; exclusão e edição de conta; edição e exclusão de procedimento), o fechamento confere de novo todos os itens já fechados do dentista. A conferência é idempotente: o ajuste tem chave `itemChave#n` única, e dois avisos ao mesmo tempo geram um ajuste só.
- **Queda no meio do fechamento:** o fechamento é gravado antes de marcar os ajustes que levou. Se a marca não chegar a ser gravada, o ajuste não volta a ficar pendente (a lista de pendentes desconta os que já estão num fechamento ativo e refaz a marca). No cancelamento, os ajustes são soltos antes de o fechamento deixar de valer.
- **Conta a pagar do repasse:** à vista, parcela 1 de 1, status `PAGO`, vencimento e pagamento em `dataPagamento`. O id é reservado na mesma gravação que muda o status (controle de versão), então dois pedidos simultâneos nunca lançam duas contas.
- Na edição de dentista (`/api/dentistas`), o percentual de comissão continua gravado; ele só muda pelas rotas de comissão.
- **Horários** (`fechadoEm`, `pagoEm`, `canceladoEm` e `criadoEm` dos ajustes): gravados como o instante real e devolvidos no horário de Brasília, sem fuso no texto (`"2026-12-31T22:30:00"`), também com o servidor em UTC.
- Valor nulo, NaN ou infinito num recebimento ou procedimento antigo conta como zero na comissão.

---

# Remuneração de dentistas, etapa 1: modelos prontos e diárias de atendimento

Plano: nota plano-remuneracao-dentistas. Decisões do Wilson: no misto, diária e percentual se somam; diárias são registradas no financeiro, com sugestão em 1 clique dos dias com atendimento realizado na agenda e lançamento manual; inteira ou meia diária; diárias entram no mesmo fechamento e na mesma conta a pagar do dentista; o financeiro confirma diárias no valor padrão e só proprietário ou sócio define valores e regras. Termos sempre de parceria ("diária de atendimento", "repasse", "fechamento"), nunca "salário", "ponto" ou "folha".

Tudo é compatível com o que existe: fechamentos antigos continuam iguais (os campos novos vêm 0), dentista sem modelo gravado segue a regra de hoje, nada é migrado.

## 25. Modelos de repasse

`modeloRemuneracao` do dentista:

| Valor | Na tela | Percentual nos procedimentos | Diária |
|---|---|---|---|
| `NENHUM` | Sem repasse | não gera | não |
| `PERCENTUAL` | Percentual | gera (retrato ou padrão, como na Fase 3) | não |
| `DIARIA` | Diária | não gera | sim |
| `MISTO` | Diária + percentual | gera, se houver percentual (o padrão pode ficar vazio) | sim |
| `VALOR_FIXO` | Valor fixo (etapa 3, seção 34) | | |

- **Dentista sem modelo gravado** (todos os de hoje): vale `PERCENTUAL` se tiver percentual padrão, senão `NENHUM`, e o cálculo é exatamente o da Fase 3. A resposta sempre traz o modelo efetivo.
- O modelo vale para o que ainda não foi fechado. O que já está em fechamento não muda.
- `semPercentual` (seção 15) só conta itens de dentista sem modelo gravado ou em `PERCENTUAL`; em `DIARIA`, `NENHUM` e `MISTO` não é aviso, é escolha.
- `VALOR_FIXO`: liberado na etapa 3 (seção 34).

### `GET /api/relatorios/comissoes/configuracao` (campos novos em cada dentista)

```json
{ "dentistaId": "...", "nome": "Ana Lima", "ativo": true, "percentualComissaoPadrao": 30.00,
  "modeloRemuneracao": "MISTO", "valorDiaria": 250.00 }
```

`valorDiaria` em reais (nulo se não definido).

### `PUT /api/relatorios/comissoes/dentistas/{dentistaId}/remuneracao` (só proprietário ou sócio)

```json
{ "modeloRemuneracao": "MISTO", "percentualComissaoPadrao": 30, "valorDiaria": 250.00 }
```

- `modeloRemuneracao`: obrigatório, um de `NENHUM`, `PERCENTUAL`, `DIARIA`, `MISTO` e, desde a etapa 3, `VALOR_FIXO`. Erro em `modeloRemuneracao`: "Modelo de comissão inválido. Informe Sem comissão, Percentual, Diária, Diária mais percentual ou Valor fixo.".
- `PERCENTUAL`: `percentualComissaoPadrao` obrigatório (0 a 100, até 2 casas): "Informe um percentual de 0 a 100, com até 2 casas decimais.".
- `MISTO`: percentual opcional (vazio = a diária cobre os procedimentos).
- `DIARIA` e `MISTO`: `valorDiaria` obrigatório, maior que zero, até R$ 100.000,00 e até 2 casas. Erro em `valorDiaria`: "Informe o valor da diária, maior que zero e com até 2 casas decimais.".
- O que não se aplica ao modelo é apagado: `NENHUM` apaga os dois; `PERCENTUAL` apaga a diária; `DIARIA` apaga o percentual.
- Resposta 200: o dentista no formato do GET acima. Outros papéis: 403 "Somente o proprietário ou um sócio pode alterar as comissões.". Dentista de outra clínica: 404.
- `PUT /comissoes/dentistas/{id}` (só o percentual, seção 21) continua valendo e não mexe no modelo.
- `GET` e `PUT /comissoes/procedimentos/{id}` (seção 21) trazem o campo novo `modeloRemuneracao`: o modelo efetivo do dentista do procedimento (nulo sem dentista). Em `DIARIA` ou `NENHUM`, o percentual do procedimento não gera repasse; a tela deve avisar.
- `PUT /api/dentistas/{id}` (cadastro) ignora `modeloRemuneracao`, `valorDiaria` e `percentualComissaoPadrao` vindos no JSON e preserva os gravados.

## 26. Diárias de atendimento

Uma diária por dentista por dia (`INTEIRA` ou `MEIA`). Valor: o padrão do dentista; a meia é a metade, com o centavo arredondado para cima (R$ 250,01 dá R$ 125,01).

### Diária (formato de resposta)

```json
{ "id": "...", "dentistaId": "...", "dentistaNome": "Ana Lima", "data": "2026-12-10", "tipo": "INTEIRA",
  "valor": 250.00, "valorPadrao": true, "origem": "AGENDA", "observacao": null,
  "situacao": "ABERTA", "fechamentoId": null, "criadoPorNome": "Wilson", "criadoEm": "2026-12-19T10:15:00" }
```

- `origem`: `AGENDA` (confirmada pela sugestão) ou `MANUAL`.
- `valorPadrao`: se o valor é o padrão do dentista para o tipo, calculado na hora.
- `situacao`: `ABERTA`, `FECHADA` ou `PAGA`; `fechamentoId` é o do fechamento ativo que a contém.
- Horário em Brasília, como na seção 24.

### `GET /api/relatorios/comissoes/diarias?dentistaId=&de=&ate=`

Período como na seção 1 (sem datas, mês atual; teto de 731 dias). `dentistaId` opcional (de outra clínica: 404). Resposta: `{ "periodo": {...}, "diarias": [Diária...], "quantidade": 3, "total": 625.00 }`, por data e depois por nome do dentista.

### `GET /api/relatorios/comissoes/diarias/sugestoes?dentistaId=&de=&ate=`

Dias com ao menos um agendamento `REALIZADO` do dentista (pelo dia de início, no horário de Brasília) que ainda não têm diária. Só dentistas em `DIARIA` ou `MISTO`. Período como acima, mas só até hoje (horário de Brasília): dia futuro não é sugerido, porque o lançamento o recusaria. Resposta: `{ "periodo": {...}, "sugestoes": [ { "dentistaId": "...", "dentistaNome": "Ana Lima", "data": "2026-12-10", "atendimentos": 4, "valor": 250.00 } ] }`, por data e nome. `valor` é a diária inteira no padrão.

### `POST /api/relatorios/comissoes/diarias` (lançamento manual, 201)

```json
{ "dentistaId": "...", "data": "2026-12-10", "tipo": "MEIA", "valor": null, "observacao": "Plantão de sábado" }
```

- `tipo`: `INTEIRA` (padrão quando ausente) ou `MEIA`. `observacao`: até 200 caracteres.
- `valor` ausente: o padrão. Informado e diferente do padrão do tipo: só proprietário ou sócio (403 "Somente o proprietário ou um sócio pode lançar diária com valor diferente do padrão."). Validação em `valor`: "Informe o valor da diária, maior que zero e com até 2 casas decimais.".
- Erros 400 por campo: `dentistaId` "Informe o dentista." / "Dentista sem modelo de diária. Altere o modelo de comissão para Diária ou Diária mais percentual."; `data` "Informe a data." / "A data da diária não pode ser posterior à data atual." / formato inválido (seção 1); `observacao` "A observação deve ter no máximo 200 caracteres.". Dentista de outra clínica: 404.
- Já existe diária do dentista no dia: 409 "Data já possui diária lançada para este dentista.".

### `POST /api/relatorios/comissoes/diarias/lote` (sugestões em 1 clique, 201)

```json
{ "dentistaId": "...", "datas": ["2026-12-10", "2026-12-11"], "tipo": "INTEIRA", "origem": "AGENDA", "observacao": null }
```

Lança cada data no valor padrão. `origem` é opcional: `AGENDA` (padrão quando ausente, para as sugestões confirmadas) ou `MANUAL` (vários dias lançados à mão); outro valor dá 400 em `origem`: "Origem inválida. Informe Sugestão da agenda ou Lançamento manual.". `observacao` é opcional, até 200 caracteres, com a mesma validação e mensagem do lançamento individual, e vai para todas as diárias do lote. Até 62 datas por pedido ("Selecione no máximo 62 datas por lançamento." em `datas`; vazio: "Selecione ao menos uma data."). Mesmas regras de dentista e data. Dias que já têm diária são pulados. Resposta: `{ "criadas": [Diária...], "ignoradas": ["2026-12-11"] }`.

### `PUT /api/relatorios/comissoes/diarias/{id}` e `DELETE /api/relatorios/comissoes/diarias/{id}`

- PUT: `{ "tipo": "INTEIRA", "valor": null, "observacao": "..." }`. Muda tipo, valor e observação (a data e o dentista não mudam; para isso, exclua e lance de novo). Mesmas regras de valor e permissão do POST. Resposta 200: a diária.
- DELETE: 204.
- Diária em fechamento ativo (`FECHADA` ou `PAGA`): 409 "Diária incluída em fechamento. Para alterá-la, cancele o fechamento.". De outra clínica ou inexistente: 404 "Diária não encontrada.".
- Quem lança, edita no padrão e exclui: quem tem `AUDITORIA_FINANCEIRA` (plano Pro ou Master, como o resto da seção 14).

## 27. Diárias na apuração, no fechamento e no pagamento

- Cada diária com `data` no período é um item `tipo` `DIARIA`, chave `d:{diariaId}`, cujo valor é a própria diária (não passa pela base nem pelo percentual). Entra no mesmo fechamento do dentista e trava pelo mesmo índice único (seção 16): nunca é paga duas vezes.
- **`GET /comissoes`**, campos novos em cada dentista: `modeloRemuneracao`, `valorDiaria`, `diarias` (todas no período, fechadas ou não), `diariasJaFechadas`, `diariasAFechar`, `quantidadeDiariasAFechar`. Em `totais`: `diarias`, `diariasJaFechadas`, `diariasAFechar`. `valorBase`, `comissaoGerada`, `jaFechada` e `aFechar` continuam só da parte percentual. `totalAFechar` = `aFechar` + `diariasAFechar` + `ajustesPendentes`. A lista de dentistas passa a vir ordenada pelo repasse total do período (`comissaoGerada` + `diarias`), do maior para o menor, depois pelo nome.
- Com `dentistaId`, os `itens` trazem também as diárias abertas: `tipo` `DIARIA`, `valorBase`, `percentual` e `baseCalculo` nulos, `valorComissao` = valor da diária, e os campos novos `diariaId` e `tipoDiaria` (nulos nos outros itens).
- **Fechamento**, campos novos: `valorDiarias` e `quantidadeDiarias`. `valorFinal` = `valorComissaoBruta` + `valorDiarias` + `valorAjustes`. `quantidadeItens` conta também as diárias. Fechamentos antigos: `valorDiarias` 0. Fechamento só de diárias é aceito.
- **Ajustes:** diária fechada não se edita nem se exclui (409); se uma edição ou exclusão cruzar com um fechamento ao mesmo tempo, a conferência do próximo fechamento gera o ajuste (`motivo` `VALOR_ALTERADO` ou `EXCLUIDO`, `tipo` `DIARIA`, campo novo `diariaId`).
- **Cancelar** o fechamento libera as diárias (voltam a `ABERTA`).
- **Pagar:** a conta a pagar continua uma só, categoria `COMISSAO`, agora com a descrição "Comissões de {nome}: dd/MM/aaaa a dd/MM/aaaa". No Contas a Pagar, no DRE e no Fluxo de Caixa a categoria `COMISSAO` tem o rótulo "Comissões e diárias de dentistas" (rótulo do Frontend; a chave não muda). A seção da tela continua "Comissões de dentistas" (decisão do Wilson).

## 28. Faturamento por dentista

Campos novos em cada dentista e nos totais: `diarias` (diárias com data no período, fechadas ou não) e `remuneracaoTotal` = `comissao` + `diarias`. `margemAposComissao` passa a descontar as diárias também (receita líquida menos a remuneração total). Dentista só com diárias no período aparece na lista.

## 29. Índices da etapa 1

`diarias_dentista`: único `(clinicaId, dentistaId, data)` e `(clinicaId, data)`, criados na partida por `ComissaoIndices`. As sugestões usam o índice de agendamentos que já existe, `(clinicaId, dentistaId, dataHoraInicio, status)`.

---

# Remuneração de dentistas, etapa 2: regras por especialidade e por procedimento

Percentual diferente por especialidade ou por procedimento, por dentista (ex.: 30% em Endodontia, 0% no resto porque a diária cobre). Só percentual; o valor fixo em reais é a etapa 3, e o formato da regra já tem `tipoCalculo` para recebê-lo sem migração. Tudo retrocompatível: dentista sem regras calcula exatamente como hoje, e fechamentos antigos não mudam.

## 30. Especialidade de cada procedimento

Cada `nomeProcedimento` tem uma especialidade fixa (sem campo novo na recepção, sem migração):

- `CLINICO_GERAL`: RESTAURACAO_RESINA, RESTAURACAO_AMALGAMA, INLAY, ONLAY, PROFILAXIA
- `ESTETICA`: FACETA_PORCELANA, FACETA_RESINA, CLAREAMENTO_CASEIRO, CLAREAMENTO_CONSULTORIO, MICROABRASAO
- `ENDODONTIA`: TRATAMENTO_CANAL_UNIRRADICULAR, TRATAMENTO_CANAL_BIRRADICULAR, TRATAMENTO_CANAL_MULTIRRADICULAR, RETRATAMENTO_CANAL
- `PERIODONTIA`: RASPAGEM_SUPRAGENGIVAL, RASPAGEM_SUBGENGIVAL, GENGIVECTOMIA, ENXERTO_GENGIVAL, CIRURGIA_PERIODONTAL
- `CIRURGIA`: EXTRACAO_SIMPLES, EXTRACAO_DENTE_SISO, FRENECTOMIA, BIOPSIA
- `IMPLANTODONTIA`: INSTALACAO_IMPLANTE, INSTALACAO_PROTESE_SOBRE_IMPLANTE, ENXERTO_OSSEO
- `PROTESE`: PROTESE_PARCIAL_REMOVIVEL, PROTESE_TOTAL, COROA_PORCELANA, COROA_METALICA, PONTE_FIXA
- `ORTODONTIA`: APARELHO_METALICO, APARELHO_ESTETICO, APARELHO_INVISIVEL, MANUTENCAO_ORTODONTICA, CONTENCAO
- `ODONTOPEDIATRIA`: SELANTE, FLUORTERAPIA, COROA_PEDIATRICA, PULPOTOMIA
- `RADIOLOGIA`: RADIOGRAFIA_PERIAPICAL, RADIOGRAFIA_PANORAMICA, TOMOGRAFIA

Onde aparece:
- `GET /api/procedimentos...`: cada procedimento traz o campo só de leitura `especialidade` (nulo sem `nomeProcedimento`). Enviado no corpo, é ignorado.
- `GET /api/relatorios/comissoes/catalogo-procedimentos` (`AUDITORIA_FINANCEIRA`): `{ "procedimentos": [ { "nomeProcedimento": "TRATAMENTO_CANAL_UNIRRADICULAR", "nome": "Tratamento de Canal (Uni)", "especialidade": "ENDODONTIA" } ], "especialidades": ["CLINICO_GERAL", ...] }`, na ordem do enum. Serve para montar a tela de regras.
- Conta avulsa (sem procedimento) e procedimento sem nome não têm especialidade: só a regra de procedimento não se aplica a eles, e vale o percentual padrão.

## 31. Regras do dentista

Regra: `{ "escopo": "ESPECIALIDADE", "especialidade": "ENDODONTIA", "nomeProcedimento": null, "tipoCalculo": "PERCENTUAL", "percentual": 30.00 }` ou `{ "escopo": "PROCEDIMENTO", "especialidade": null, "nomeProcedimento": "EXTRACAO_DENTE_SISO", "tipoCalculo": "PERCENTUAL", "percentual": 0 }`.

- `percentual` de 0 a 100, até 2 casas; **0 é válido** (procedimento coberto pela diária, sem comissão).
- `tipoCalculo` opcional; `PERCENTUAL` quando ausente. `VALOR_FIXO` a partir da etapa 3 (seção 35).
- As regras ficam no dentista, fora de `/api/dentistas` (não aparecem nem são gravadas pelo cadastro).
- Valem nos modelos `PERCENTUAL` e `MISTO` (e no dentista antigo sem modelo). Em `DIARIA` e `NENHUM` ficam guardadas, mas não geram comissão (a regra da seção 25 continua).

### `GET /api/relatorios/comissoes/dentistas/{dentistaId}/regras`

`AUDITORIA_FINANCEIRA`. Resposta: `{ "dentistaId": "...", "nome": "Ana Lima", "modeloRemuneracao": "MISTO", "percentualComissaoPadrao": null, "regras": [Regra...] }`, primeiro as de especialidade (na ordem do enum), depois as de procedimento (na ordem do enum). Dentista de outra clínica: 404.

### `PUT /api/relatorios/comissoes/dentistas/{dentistaId}/regras` (só proprietário ou sócio)

Corpo `{ "regras": [Regra...] }`: **substitui** a lista inteira (lista vazia apaga todas). Resposta 200 no formato do GET. Erros 400, com o campo indicando a posição (`regras[2].percentual`):
- `regras[i].escopo`: "Tipo de regra inválido. Informe Especialidade ou Procedimento."
- `regras[i].especialidade`: "Selecione a especialidade da regra." (ausente ou inválida, no escopo `ESPECIALIDADE`)
- `regras[i].nomeProcedimento`: "Selecione o procedimento da regra." (ausente ou inválido, no escopo `PROCEDIMENTO`)
- `regras[i].tipoCalculo`: "Tipo de cálculo inválido. Informe Percentual ou Valor fixo." (etapa 3)
- `regras[i].percentual`: "Informe um percentual de 0 a 100, com até 2 casas decimais."
- duplicada: `regras[i].especialidade` "Já existe uma regra para esta especialidade." ou `regras[i].nomeProcedimento` "Já existe uma regra para este procedimento."

Outros papéis: 403 "Somente o proprietário ou um sócio pode alterar as comissões.". O campo que não pertence ao escopo é ignorado e volta nulo.

`GET /comissoes/configuracao` e `PUT /comissoes/dentistas/{id}/remuneracao` passam a trazer `regras` em cada dentista (mesmo formato), para o resumo da tela.

## 32. Prioridade e retrato do percentual

O percentual de um procedimento é resolvido nesta ordem:
1. ajuste manual no procedimento (`PUT /comissoes/procedimentos/{id}`);
2. regra do procedimento (`nomeProcedimento`);
3. regra da especialidade;
4. percentual padrão do dentista.

- **Retrato, como hoje:** a regra é resolvida e congelada quando o procedimento ganha ou troca de dentista, quando a conta a receber nasce com dentista (com procedimento, pela regra dele; avulsa, pelo padrão) e quando a conta troca de dentista (pela regra do procedimento que a conta terá depois da edição, se o mesmo PUT também vincular um procedimento). Mudar as regras depois não reescreve o que já foi lançado (igual ao percentual padrão).
- **Trocar o `nomeProcedimento`** de um procedimento com dentista refaz o retrato pela regra do novo procedimento e o leva às contas dele, quando o dentista tem regras e o retrato veio de regra ou do padrão. Ajuste manual e retrato anterior a esta etapa com valor gravado (origem desconhecida, pode ter sido manual) não mudam; procedimento sem retrato (por exemplo, depois de remover o ajuste manual sem regra que se aplique) é recalculado. Dentista sem regras: como hoje, nada muda. O que já está em fechamento não muda.
- **Origem do percentual** (`origemPercentual`): `MANUAL`, `PROCEDIMENTO`, `ESPECIALIDADE` ou `PADRAO`. Gravada junto com o retrato no procedimento e nas contas. Item sem retrato (usa o padrão atual do dentista): `PADRAO`. Retrato gravado antes desta etapa: `null` (origem desconhecida).
- `PUT /comissoes/procedimentos/{id}` com percentual grava `MANUAL` no procedimento e nas contas. Com `null` remove o ajuste: se uma regra se aplica, retrata a regra (origem `PROCEDIMENTO` ou `ESPECIALIDADE`); senão, como hoje, fica sem retrato e vale o padrão atual do dentista (origem `PADRAO`).
- `origemPercentualComissao` aparece, só de leitura, em `/api/contas-receber` (ao lado de `percentualComissaoAplicado`); enviado no corpo, é ignorado.
- Percentual zero vindo de regra (`PROCEDIMENTO` ou `ESPECIALIDADE`) não conta em `semPercentual`: é escolha do dono (coberto pela diária). Zero manual ou falta de percentual continuam contando, como hoje.

## 33. Onde a origem aparece

- `GET /comissoes` com `dentistaId`: cada item traz `origemPercentual` (nulo nas diárias).
- Fechamento: cada item traz `origemPercentual`, congelado no momento do fechamento (nulo nos fechamentos anteriores a esta etapa e nas diárias).
- `GET` e `PUT /comissoes/procedimentos/{id}`: campos novos `especialidade`, `origemPercentual` e `percentualPelaRegra` (o que as regras e o padrão dariam hoje, sem o ajuste manual; para a tela mostrar "a regra daria 30%").
- O cálculo (`base × percentual ÷ 100`, item a item, meio para cima) não muda.

---

# Remuneração de dentistas, etapa 3: valor fixo em reais por procedimento

Valor fixo em reais por procedimento, como modelo pronto do dentista, em regras por especialidade e por procedimento e no ajuste manual do procedimento. Usa a mesma prioridade, o mesmo retrato e a mesma origem da etapa 2. Tudo retrocompatível: fechamentos antigos não mudam, e dentista sem valor fixo calcula exatamente como hoje. **Valores fixos de configuração trafegam em centavos inteiros** (campos com o sufixo `Centavos`); os valores dos relatórios continuam em reais.

## 34. Modelo `VALOR_FIXO` e valor fixo padrão

| Valor | Na tela | Comissão nos procedimentos | Diária |
|---|---|---|---|
| `VALOR_FIXO` | Valor fixo | valor fixo por procedimento (retrato, regra ou padrão) | não |
| `MISTO` | Diária mais percentual ou Diária mais valor fixo | percentual **ou** valor fixo padrão (os dois podem ficar vazios) | sim |

`PUT /comissoes/dentistas/{dentistaId}/remuneracao` ganha `valorFixoPadraoCentavos` (inteiro):
- `VALOR_FIXO`: obrigatório, de 1 a 10000000 (R$ 100.000,00). Percentual e diária são removidos.
- `MISTO`: opcional; informado junto com `percentualComissaoPadrao`, 400 em `valorFixoPadraoCentavos`: "Informe apenas o percentual ou o valor fixo.".
- `NENHUM`, `PERCENTUAL` e `DIARIA`: o valor fixo padrão é removido.
- Erro em `valorFixoPadraoCentavos`: "Informe um valor fixo maior que zero e de até R$ 100.000,00.".
- `modeloRemuneracao` inválido: "Modelo de comissão inválido. Informe Sem comissão, Percentual, Diária, Diária mais percentual ou Valor fixo.".
- `valorFixoPadraoCentavos` aparece em cada dentista de `GET /comissoes/configuracao`, da resposta deste PUT, de `GET/PUT .../regras` e de `GET /comissoes` (nulo quando não há).
- Valor fixo zero não existe: "Coberto pela diária" continua sendo percentual 0.
- `semPercentual` passa a contar também os itens sem comissão definida de dentista em `VALOR_FIXO`.

## 35. Regras e ajuste manual com valor fixo

Regra: `{ "escopo": "PROCEDIMENTO", "nomeProcedimento": "TRATAMENTO_CANAL_UNIRRADICULAR", "tipoCalculo": "VALOR_FIXO", "valorFixoCentavos": 15000, "percentual": null }`.
- `tipoCalculo`: `PERCENTUAL` (padrão quando ausente) ou `VALOR_FIXO`. Inválido: 400 em `regras[i].tipoCalculo`: "Tipo de cálculo inválido. Informe Percentual ou Valor fixo.".
- `VALOR_FIXO`: `valorFixoCentavos` obrigatório (1 a 10000000), erro em `regras[i].valorFixoCentavos` com a mensagem do valor fixo; `percentual` é ignorado e volta nulo. `PERCENTUAL`: como na etapa 2; `valorFixoCentavos` é ignorado e volta nulo.
- Regras de valor fixo valem nos modelos `PERCENTUAL`, `MISTO` e `VALOR_FIXO` (e no dentista sem modelo). Em `DIARIA` e `NENHUM` ficam guardadas, sem gerar comissão.
- A prioridade da seção 32 não muda: manual, regra do procedimento, regra da especialidade, padrão (valor fixo padrão quando existir, senão percentual padrão). Uma regra de percentual pode vencer um padrão de valor fixo e vice-versa.

`PUT /comissoes/procedimentos/{id}`: corpo `{ "percentualComissaoAplicado": null, "valorFixoComissaoCentavos": 15000 }`.
- Só um dos dois (os dois: 400 em `valorFixoComissaoCentavos`, "Informe apenas o percentual ou o valor fixo."). Valor fixo inválido: mensagem do valor fixo, em `valorFixoComissaoCentavos`.
- Qualquer um grava origem `MANUAL`. Os dois nulos removem o ajuste, como na etapa 2 (retrata a regra que se aplica, de qualquer tipo).
- `GET` e `PUT` trazem os campos novos: `tipoCalculo` (`PERCENTUAL`, `VALOR_FIXO` ou nulo sem comissão), `valorFixoComissaoCentavos` (retrato), `valorFixoPadraoDoDentistaCentavos`, `valorFixoPelaRegraCentavos` (ao lado de `percentualPelaRegra`; só um dos dois vem preenchido) e `valorFixoAcimaDoValor`.

## 36. Retrato, parcelas e cálculo

- **Retrato:** `valorFixoComissaoCentavos` fica no procedimento e nas contas a receber, ao lado de `percentualComissaoAplicado`, nos mesmos momentos da seção 32 e com a mesma `origemPercentualComissao`. Só um dos dois fica preenchido. Em `/api/contas-receber` aparece só de leitura, com `valorFixoDaParcelaCentavos` (a parte desta parcela).
- **Rateio nas parcelas:** a conta guarda o valor fixo do atendimento inteiro, e cada parcela recebe a sua parte por `Parcelamento.dividir(valorFixo, numeroParcelas)`. As primeiras partes são iguais e a última absorve os centavos. Conta à vista ou avulsa: o valor inteiro. Cada conta conta como um atendimento: duas contas avulsas ligadas ao mesmo procedimento pagam o valor fixo duas vezes.
- **Base `PRODUZIDO`:** procedimento `CONCLUIDO` rende o valor fixo inteiro, qualquer que seja o valor do procedimento. **Convênio com valor 0 funciona:** procedimento de valor 0 com dentista entra como item (`valorBase` 0) quando há valor fixo. Mudar o valor do procedimento não muda a comissão.
- **Bases de recebido:** cada recebimento rende a parte da parcela proporcional ao que o paciente efetivamente pagou: `parte × min(valor bruto recebido, valor da parcela) ÷ valor da parcela`, meio para cima. A taxa do Asaas não reduz o valor fixo, porque o cálculo usa o bruto também na base `RECEBIDO_LIQUIDO`. `valorBase` do item continua sendo a base da clínica. Pagamentos parciais somam a parte inteira quando a parcela é quitada (pode haver diferença de 1 centavo pelo arredondamento de cada recebimento). Nas bases de recebido, conta de valor 0 não tem recebimento e não gera comissão: convênio sem cobrança precisa da base `PRODUZIDO`.
- **Valor fixo maior que o valor do procedimento:** permitido (convênio, procedimento cortesia), sem 400. Sinalizado em `valorFixoAcimaDoValor: true` no `GET` e no `PUT` de `/comissoes/procedimentos/{id}`, para a tela avisar.

## 37. Ajustes, fechamento e relatórios

- **Item** (`GET /comissoes` com `dentistaId` e fechamento), campos novos: `tipoCalculo` (nulo nas diárias e em itens sem comissão) e `valorFixoCentavos` (a parte da parcela, ou o valor do procedimento na base `PRODUZIDO`; nulo no percentual). No item de valor fixo, `percentual` vem nulo.
- **Fechamento:** o item congela `tipoCalculo`, `valorFixoCentavos` e o valor da parcela. `valorComissaoBruta` soma percentual e valor fixo; fechamentos antigos não mudam.
- **Ajustes:** a conciliação da seção 18 recalcula o item de valor fixo pelos valores congelados. Estorno, chargeback, devolução parcial e exclusão geram ajuste proporcional ao bruto que deixou de ser recebido. Taxa do Asaas que chega depois não gera ajuste. Na base `PRODUZIDO`, procedimento que deixa de estar `CONCLUIDO` ou é excluído gera ajuste do valor fixo inteiro; mudança de valor não gera ajuste. O ajuste traz o campo novo `valorFixoCentavos`.
- **Totais:** `comissaoGerada`, `jaFechada`, `aFechar` (`GET /comissoes`) e `comissao`, `remuneracaoTotal` (faturamento por dentista) já somam o valor fixo, sem campo novo.
- **Exportações:** são geradas na tela a partir destes mesmos campos; o backend não tem exportação própria.

## 38. Compatibilidade

Nada é migrado. Dentista, regra, procedimento e conta sem valor fixo calculam como na etapa 2. Fechamentos e ajustes antigos não trazem os campos novos (nulos).
