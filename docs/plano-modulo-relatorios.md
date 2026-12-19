[274 lines total]
# Plano Técnico: Módulo de Relatórios do Bokka

## Resumo Executivo
Este plano organiza a criação do módulo dedicado de Relatórios do Bokka (`/relatorios`), separado dos cards resumidos do Dashboard e do Financeiro, em 3 fases incrementais. A Fase 1 é enxuta, reaproveita grande parte da infraestrutura já construída no backend e no frontend, corrige a divergência atual entre o gráfico de Produtividade e a regra de caixa do Financeiro (`AgregacaoDiariaService.resumirPagamentos`) e entrega imediatamente os relatórios anunciados no site comercial (DRE com rentabilidade, fluxo de caixa detalhado, faturamento, inadimplência e produtividade por dentista).

---

## Alinhamento com o Site Comercial (`bokka-site/planos.html`)

Ao confrontar `bokka-site/planos.html` com o código atual e com a decisão de 11/12 (relatórios básicos no Start; avançados no Pro e no Master), há três conflitos objetivos:

1. **Produtividade e rentabilidade anunciadas só no Master, sem selo Em breve (`planos.html:132,194`):**
   - Hoje o card `ProdutividadeCard` (9 métricas) já funciona para todos os planos, inclusive Start, e a decisão de 11/12 mantém relatórios básicos no Start e avançados no Pro e no Master.
   - O relatório de rentabilidade não existe no código atual, embora esteja anunciado no Master sem o selo "Em breve" (risco comercial e de expectativa frustrada).
2. **Fluxo de caixa anunciado como exclusivo de Pro e Master (`planos.html:121,191`):**
   - No código atual, `FluxoCaixaCard` (últimos 6 meses) já aparece na tela Financeiro para todos os planos, inclusive Start.
3. **DRE e comissões de dentistas parceiros no Pro e Master com selo Em breve (`planos.html:121,193`):**
   - Este ponto está alinhado à decisão de 11/12, mas coloca DRE (Fase 1, pronta rápido) na mesma linha de Comissões (Fase 3, exige mudança de schema).

**Recomendação objetiva:** seguir a decisão de 11/12 (essenciais no Start; avançados no Pro e Master) e entregar a **margem de rentabilidade (%) já dentro do DRE na Fase 1**, tornando o anúncio verdadeiro rapidamente. Em paralelo à subida da Fase 1, atualizar `bokka-site/planos.html` para:
- **Start:** "Painel de produtividade e relatórios essenciais (agenda, resumo de faturamento e contas em atraso)".
- **Pro e Master:** "Fluxo de caixa detalhado e projetado", "DRE gerencial com lucro e margem de rentabilidade" (sem selo "Em breve"), "Produtividade por dentista" e, em linha separada, "Comissões de dentistas parceiros" (mantendo "Em breve" até a Fase 3).
- **Master:** caso o Wilson queira manter diferenciação também em relatórios além de escala ilimitada e implantação guiada, reservar para o Master apenas as análises comparativas avançadas (comparação customizada livre entre períodos e rentabilidade por procedimento na Fase 2/3) ou manter todos os relatórios avançados no Pro e Master e retirar a exclusividade contraditória do Master no site.

---

## 1. O Que Já Existe e Pode Ser Reaproveitado

### Backend (`src/main/java/com/example/demo/`)
- **`service/AgregacaoDiariaService.java` (linhas 46-341):** já possui agregações MongoDB isoladas por `clinicaId` e protegidas contra diferença de fuso via `FusoGravacao` e `FusoBrasil`:
  - `contarAgendamentosPorDiaEStatus` (linhas 103-125), com suporte a `dentistaId`;
  - `contarNovosPacientesPorDia` (linhas 131-145);
  - `somarAReceberPorDia` (linhas 182-200) e `saldoEmAbertoVencidoAntesDe` (linhas 203-218);
  - `faixaDeAnos*` (linhas 221-244) e `diasComMovimento` (linhas 251-258).
  - **Achado confirmado no código atual:** `resumirPagamentos` (linhas 153-176) e `faixaDeAnosPagamentos` (linhas 235-238) **ainda usam a regra antiga**: filtram apenas `status == PAGO` por `dataPagamento` e somam `valorPago` bruto. Isso ignora baixas parciais, usa data de quitação em vez de `recebimentos[].data` e não desconta `taxaAsaas` (`valorLiquido`), gerando divergência com o Dashboard e com a tela Financeiro (`lib/caixa.ts`). Alinhar este método é pré-requisito da Fase 1.
- **`service/ProdutividadeService.java` (linhas 47-412) e `controller/ProdutividadeController.java` (linhas 15-31):** motor completo das 9 métricas (`MetricaProdutividadeEnum.java:4-43`), autorização por métrica, cálculo de variação (`variacao`, linhas 319-332), corte do período anterior equivalente (`util/JanelaProdutividade.java:64-88`) e suporte pronto a `dentistaId` nas métricas de agenda (`dentistaDaAgenda`, linhas 360-368, hoje ainda não exposto na UI do card).
- **`util/FusoBrasil.java` (linhas 7-20) e `util/FusoGravacao.java` (linhas 13-26):** utilitários já testados para garantir consistência entre VPS em UTC e ambiente local em `America/Sao_Paulo`.
- **`enums/PlanoEnum.java` (linhas 7-62) e `service/PlanoLimiteService.java` (linhas 23-129):** infraestrutura consolidada de travas por plano no `AssinaturaFilter` (`403 FORA_DO_PLANO`), preservando `TRIAL` e `CORTESIA` sem bloqueio.

### Frontend (`odonto-clinic-web/src/`)
- **`lib/caixa.ts` (linhas 20-48):** implementa a regra oficial vigente de receita líquida por mês (`recebimentos[]` não estornados pela `data`, usando `valorLiquido ?? valor`, mais compatibilidade de contas antigas sem histórico). Serve como especificação exata para a nova agregação do backend.
- **`components/fluxo/FluxoCaixaCard.tsx` (linhas 58-186), `GraficoFluxoCaixa.tsx` e `lib/fluxoCaixa.ts` (linhas 1-125):** gráfico com suporte a lucro negativo (`escalaFluxo`), totais acessíveis, tabela `sr-only`, mascaramento via `FinancialVisibilityContext` e integração com `MenuExportar`.
- **`components/produtividade/ProdutividadeCard.tsx` (linhas 113-501), `ControlePeriodo`, `GraficoProdutividade` e `MenuExportar.tsx` (linhas 41-132):** seletor de período, comparação sobreposta com período anterior, `SeloVariacao` (linhas 64-107) e bloqueio automático quando os valores financeiros estão ocultos pelo olho.
- **`components/produtividade/useExportacao.ts` (linhas 28-69) e `lib/exportacao.ts` (linhas 1-431):** motor completo no navegador para CSV (pt-BR `;`, BOM UTF-8, proteção contra fórmula em `protegerTexto`, linhas 82-84), XLSX (`write-excel-file`, lazy-loaded, negativos em vermelho, linhas 164-246) e PDF (`jspdf` + `jspdf-autotable`, lazy-loaded, identidade visual `B Bokka`, cabeçalho, resumo, tabela paginada e rodapé, linhas 265-416). Requer apenas 3 pequenas extensões para o módulo de relatórios (descritas na seção 5).
- **`services/assinaturaService.ts` (linhas 72-103) e `components/AvisoForaDoPlano.tsx`:** padrão pronto para `useRecursoForaDoPlano` e aviso de upgrade sem disparar chamadas proibidas no Start.

---

## 2. Catálogo de Relatórios por Fase

### Pré-requisito de abertura (Fase 1A)
Atualizar `AgregacaoDiariaService.resumirPagamentos()` e `faixaDeAnosPagamentos()` para usar `recebimentos[]` + `valorLiquido` + fallback legado, alinhando o `ProdutividadeCard` existente e todos os novos relatórios financeiros à mesma fonte de verdade.

### Fase 1: Dados Prontos (valor imediato e alinhamento ao site)

| Relatório | Fonte no MongoDB | Fórmulas principais | Plano |
|---|---|---|---|
| **1. Produtividade da clínica e por dentista** | `agendamentos`, `pacientes`, `contas_receber` (via `ProdutividadeService` + agregação agrupada por `dentistaId`) | Consultas realizadas, faltas, cancelamentos, comparecimento = `realizadas / (realizadas + faltas) * 100`, novos pacientes, faturamento líquido, ticket médio = `receita líquida / pacientes pagantes distintos`. Ranking por dentista na agenda. | **Start:** visão geral da clínica (períodos padrão). **Pro e Master:** filtro e comparativo entre dentistas + comparação customizada. |
| **2. Faturamento e recebimentos** | `contas_receber.recebimentos[]` (+ fallback legado) | Receita bruta = `soma(valor)`; Taxas Asaas = `soma(valor - valorLiquido)` (quando há taxa); Receita líquida = `soma(valorLiquido ?? valor)`; quebra por `forma` (Pix, Cartão, Dinheiro, Boleto, etc.) e por `origem` (`MANUAL` vs `ASAAS`); estornos/chargebacks listados à parte. | **Start:** resumo mensal simples. **Pro e Master:** quebra por forma/origem, taxas Asaas, séries diárias e comparação customizada. |
| **3. Fluxo de caixa detalhado** | `contas_receber.recebimentos[]` (realizado), `contas_pagar` (`PAGO` em `dataPagamento`), e títulos em aberto (`PENDENTE`/`ATRASADO` por `dataVencimento`) | Entradas realizadas (líquidas), Saídas pagas, Resultado do período = `entradas - saídas`, Saldo acumulado no recorte, Previsto a receber = `soma(max(0, valorTotal - valorPago))`, Previsto a pagar = `soma(valor)`. Valor a cair no cartão (`creditoPrevistoEm > hoje`) informado em linha de apoio. | **Pro e Master** (o card resumido de 6 meses no Financeiro permanece visível como hoje; o relatório detalhado e projetado fica no Pro e Master). |
| **4. DRE gerencial e rentabilidade** | `contas_receber.recebimentos[]` (+ legado) e `contas_pagar` (`PAGO` em `dataPagamento`, agrupado por `CategoriaContaPagarEnum`) | `Receita Bruta` `(-)` `Taxas de recebimento (Asaas)` `(=)` `Receita Líquida` `(-)` `Custos e Despesas Operacionais` (por categoria: Material Odontológico, Equipamento, Salário, Aluguel, Água, Luz, Internet, Manutenção, Imposto, Outro) `(=)` `Resultado Líquido`. **Rentabilidade (Margem Líquida %)** = `Resultado Líquido / Receita Líquida * 100` (nula se receita líquida for zero). Evolução mensal e comparação com período anterior. | **Pro e Master** |
| **5. Inadimplência e contas a receber** | `contas_receber` (`status in [PENDENTE, ATRASADO]` e saldo > 0) | Saldo em aberto = `max(0, valorTotal - valorPago)`; dias de atraso = `hojeBrasil - dataVencimento`; faixas de atraso (1 a 30, 31 a 60, 61 a 90, acima de 90 dias); taxa de inadimplência = `saldo vencido em aberto / total com vencimento até a data de corte * 100`; lista paginada de títulos atrasados. | **Start:** resumo de total em atraso e lista simples. **Pro e Master:** faixas de atraso (aging), taxa de inadimplência, evolução e exportação detalhada. |

### Fase 2: Novas Agregações (sem alteração de schema)

| Relatório | Fonte no MongoDB | Fórmulas principais | Plano |
|---|---|---|---|
| **6. Procedimentos e conversão de orçamentos** | `procedimentos` (`nomeProcedimento`, `status`, `valor`, `dataRealizacao`, `createdAt`) | Ranking por quantidade e valor orçado/concluído; taxa de conversão = `(AGENDADO + EM_ANDAMENTO + CONCLUIDO) / total de orçamentos não excluídos * 100`. Observação: sem histórico de mudança de status, usa `status` atual no recorte de `createdAt`/`dataRealizacao`. | **Pro e Master** |
| **7. Retenção e retorno de pacientes** | `agendamentos` (`status == REALIZADO`, `pacienteId`, `dataHoraInicio`) | Pacientes atendidos no período, taxa de retorno = `pacientes com 2 ou mais consultas realizadas / total atendidos * 100`, lista acionável de pacientes sem consulta há mais de 6 ou 12 meses. | **Pro e Master** |
| **8. Origem de pacientes (aquisição)** | `pacientes` (`comoConheceu`, `createdAt`) cruzado com `contas_receber` | Novos pacientes e participação (%) por canal (`INDICACAO`, `INSTAGRAM`, `GOOGLE`, `OUTRO`, não informado) e receita líquida gerada pelos pacientes de cada canal no período. | **Pro e Master** |
| **9. Estoque e validade** | `estoque` (`categoria`, `quantidadeAtual`, `quantidadeMinima`, `valorCompra`, `dataValidade`) | Valor imobilizado = `soma(quantidadeAtual * valorCompra)` por categoria; lista de itens abaixo do mínimo (`quantidadeAtual <= quantidadeMinima`); vencidos e a vencer em 30, 60 e 90 dias. | **Pro e Master** (mesma régua do módulo Estoque) |

### Fase 3: Mudança de Schema (dentista vinculado ao financeiro e comissões)

| Relatório | Fonte no MongoDB | Fórmulas principais | Plano |
|---|---|---|---|
| **10. Comissões de dentistas parceiros** | Novos campos em `dentistas`, `procedimentos`, `contas_receber` + nova coleção `fechamentos_comissao` | Base configurada (padrão: recebido líquido) multiplicada pelo percentual aplicado ao atendimento, menos ajustes de estorno/chargeback de períodos já fechados. | **Pro e Master** |
| **11. Faturamento e rentabilidade por dentista** | `contas_receber` (com `dentistaId`) e `procedimentos` (com `dentistaId`) | Receita líquida, volume de procedimentos concluídos, ticket médio por dentista e margem líquida após comissão. | **Pro e Master** (ou Master, conforme Decisão 1) |

---

## 3. Regras Financeiras Obrigatórias (Paridade com a Tela do Financeiro)

Todo relatório financeiro no backend deve obedecer integralmente às regras já consolidadas em `lib/caixa.ts` e `docs/contrato-caixa-financeiro.md`, garantindo zero divergência entre Dashboard, Financeiro e Relatórios:

1. **Baixa parcial:** cada item de `conta.recebimentos[]` com `estornadoEm == null` entra no dia de `recebimento.data`, independentemente de a conta mãe ainda estar `PENDENTE` ou `ATRASADO`.
2. **Estorno total e chargeback:** recebimentos com `estornadoEm != null` **nunca** entram em receita bruta, receita líquida, fluxo de caixa ou DRE. Aparecem apenas em contadores informativos de estorno/chargeback quando relevante. Em disputa ganha, o novo recebimento inserido pelo backend (`estornadoEm == null`) volta a contar normalmente na sua data.
3. **Estorno parcial:** `BaixaContaReceberAsaas.registrarDevolucao()` já desconta o valor devolvido diretamente de `recebimento.valor` e grava o total devolvido em `recebimento.valorDevolvido`. Os relatórios **nunca** podem subtrair `valorDevolvido` de novo.
4. **Taxa do Asaas e identidade contábil do DRE:**
   - Receita líquida do recebimento = `recebimento.valorLiquido != null ? recebimento.valorLiquido : recebimento.valor` (já com piso zero e taxa cheia descontada).
   - Receita bruta do recebimento = `recebimento.valor`.
   - Dedução de taxa exibida no DRE = `max(0, receitaBruta - receitaLiquida)`, garantindo que `Receita Bruta - Taxas Asaas = Receita Líquida` feche exatamente ao centavo mesmo quando a taxa ultrapassar o valor aplicado.
5. **Compatibilidade com contas legadas (anteriores ao array `recebimentos[]`):**
   - Calcular `comHistorico = soma(recebimentos não estornados .valor)`.
   - Calcular `pago = conta.valorPago ?? (conta.status == PAGO ? conta.valorTotal : 0)`.
   - Calcular `semHistorico = pago - comHistorico`.
   - Se `semHistorico > 0` e `conta.status == PAGO` e `conta.dataPagamento != null`, somar `semHistorico` em `conta.dataPagamento` como receita bruta e líquida (taxa = 0).
6. **Crédito futuro no cartão (`creditoPrevistoEm`):** o valor pago no cartão já entra na receita do dia do pagamento (regra atual do Bokka), e o relatório de Fluxo de Caixa exibe à parte o total ainda com `creditoPrevistoEm > hojeBrasil` ("A creditar no cartão") para explicar diferenças frente ao saldo disponível no Asaas.
7. **Fuso horário do Brasil:**
   - Data de referência "hoje" sempre via `FusoBrasil.hoje(relogio)` (`America/Sao_Paulo`).
   - Campos `LocalDate`/`LocalDateTime` de negócio (`recebimentos.data`, `dataPagamento`, `dataVencimento`, `dataHoraInicio`, `dataRealizacao`) filtrados e agrupados com `FusoGravacao.zona()` e `FusoGravacao.idMongo()` (evita deslocamento de 1 dia quando a VPS roda em UTC).
   - Timestamps `createdAt` filtrados por instante em `America/Sao_Paulo` e agrupados com timezone `America/Sao_Paulo`.
8. **Precisão monetária:** toda soma, divisão e variação no backend usa `BigDecimal` com escala 2 (`HALF_UP`), nunca acumulando erros de `double`.

---

## 4. Contrato dos Endpoints, Permissões e Isolamento por `clinicaId`

### Endpoints da Fase 1 (`RelatorioController`, prefixo `/api/relatorios`)

| Método e Rota | Parâmetros principais | Permissão (`SecurityConfig`) | Plano |
|---|---|---|---|
| `GET /api/relatorios/produtividade/dentistas` | `de`, `ate`, `comparar` (`NENHUM`\|`ANTERIOR`\|`CUSTOM`), `compDe`, `compAte` | `AGENDAMENTOS` | Pro e Master |
| `GET /api/relatorios/faturamento` | `de`, `ate`, `granularidade` (`DIA`\|`MES`), `formaPagamento`, `origem` (`MANUAL`\|`ASAAS`), `comparar`, `compDe`, `compAte` | `AUDITORIA_FINANCEIRA` | Start (resumo sem `comparar=CUSTOM` nem filtros avançados) / Pro e Master (completo) |
| `GET /api/relatorios/fluxo-caixa` | `de`, `ate`, `granularidade` (`DIA`\|`MES`), `incluirPrevisto` (`true`\|`false`) | `AUDITORIA_FINANCEIRA` | Pro e Master |
| `GET /api/relatorios/dre` | `de`, `ate`, `comparar` (`NENHUM`\|`ANTERIOR`\|`CUSTOM`), `compDe`, `compAte` | `AUDITORIA_FINANCEIRA` | Pro e Master |
| `GET /api/relatorios/inadimplencia` | `ate` (padrão hoje), `faixa` (`TODAS`\|`ATE_30`\|`31_60`\|`61_90`\|`MAIS_90`), `pagina` (0..10000), `tamanho` (1..100) | `AUDITORIA_FINANCEIRA` | Start (totais e lista básica) / Pro e Master (faixas aging e taxa) |

*Observação:* o relatório de Produtividade geral da clínica na Fase 1 reutiliza `GET /api/dashboard/produtividade` (que já aceita `dentistaId`, `metrica`, `periodo`, `referencia` e autoriza por métrica em `ProdutividadeService.java:71-74`).

### Endpoints das Fases 2 e 3
- **Fase 2:** `GET /api/relatorios/procedimentos` (`PROCEDIMENTOS`), `GET /api/relatorios/retencao` (`PACIENTES` + `AGENDAMENTOS`), `GET /api/relatorios/origem-pacientes` (`PACIENTES`), `GET /api/relatorios/estoque` (`ESTOQUE`), todos Pro e Master.
- **Fase 3:** `GET /api/relatorios/comissoes`, `POST /api/relatorios/comissoes/fechamentos`, `GET /api/relatorios/comissoes/fechamentos`, `POST /api/relatorios/comissoes/fechamentos/{id}/pagar` (`AUDITORIA_FINANCEIRA`, Pro e Master) e `GET /api/relatorios/dentistas/faturamento` (`AUDITORIA_FINANCEIRA`, Pro e Master).

### Regras de autorização, plano e segurança
1. **Quem vê faturamento e comissão:** somente usuários com `AUDITORIA_FINANCEIRA` (por padrão em `RoleEnum.java`: `PROPRIETARIO`, `SOCIO`, `ADMINISTRADOR` e `FINANCEIRO`). Dentistas, recepcionistas, estoquistas e auxiliares **nunca** acessam faturamento, DRE, fluxo de caixa, inadimplência ou comissões de terceiros (`403`).
2. **Isolamento multi-tenant (`clinicaId`):** toda query e agregação começa obrigatoriamente por `clinicaId = AuthContextHelper.currentClinicaId()`. Filtros por `dentistaId` ou `pacienteId` validam existência na mesma clínica (`404` se pertencer a outra clínica).
3. **Bloqueio por plano:** `PlanoEnum` ganha o método `relatoriosAvancados()` (`false` no Start, `true` no Pro e Master). `PlanoLimiteService.moduloBloqueado` bloqueia as rotas avançadas no Start com `403` e `codigo: "FORA_DO_PLANO"`. `TRIAL` e `CORTESIA` permanecem sem trava.
4. **Limites de validação:** `de <= ate`; granularidade `DIA` limitada a no máximo 731 dias (2 anos); granularidade `MES` limitada a no máximo 60 meses (5 anos); `pagina` de 0 a `10_000`; `tamanho` de 1 a `100`.
5. **LGPD e sigilo clínico:** relatórios financeiros (inadimplência, faturamento, DRE, fluxo de caixa e comissões) nunca incluem CPF completo do paciente nem dados clínicos (dente, face, diagnóstico, observações técnicas). Na inadimplência, o paciente é identificado apenas por nome completo e identificador interno (com link para a ficha apenas para quem tem permissão `PACIENTES`).

---

## 5. Telas, Navegação e Exportação (PDF, XLSX e CSV)

### Navegação e estrutura de telas
- **Menu lateral (`Sidebar.tsx`):** novo item **"Relatórios"** no grupo **"Gestão"** (ícone `BarChart3`), visível para quem possuir ao menos uma permissão entre `AUDITORIA_FINANCEIRA`, `AGENDAMENTOS`, `PACIENTES` e `ESTOQUE`.
- **Hub `/relatorios`:** página de catálogo organizada por categorias (Financeiro, Operacional e Agenda, Pacientes, Estoque, Comissões). Exibe apenas os relatórios compatíveis com as permissões do usuário. Relatórios de planos superiores aparecem com selo discreto do plano (ex.: "Pro") e abrem com `AvisoForaDoPlano` sem disparar requisição 403 no Start.
- **Telas dedicadas da Fase 1:**
  - `/relatorios/dre` (DRE gerencial e rentabilidade)
  - `/relatorios/fluxo-caixa` (Fluxo de caixa realizado e previsto)
  - `/relatorios/faturamento` (Faturamento, formas de pagamento, origem e taxas)
  - `/relatorios/inadimplencia` (Aging de atrasos e títulos pendentes)
  - `/relatorios/produtividade` (Versão detalhada das 9 métricas + comparativo por dentista)
- **Layout padrão das telas de relatório:**
  1. Cabeçalho com trilha (`Relatórios / Nome do relatório`), título, botão de olho (`VisibilityToggle` para relatórios financeiros) e `MenuExportar`.
  2. Barra de filtros: atalhos rápidos (Este mês, Mês passado, Últimos 3 meses, Este ano), seletor de datas `De` / `Até`, controle de comparação (Período anterior ou Período personalizado) e filtros específicos do relatório.
  3. Faixa de KPIs com selo de variação (`SeloVariacao` reaproveitado de `ProdutividadeCard.tsx`).
  4. Gráfico principal (reutilizando `GraficoFluxoCaixa` e `GraficoProdutividade` e seguindo tokens `bokka-*` + variáveis CSS `--positive`, `--negative`, `--profit`, `--line`, `--compare`).
  5. Tabela analítica com ordenação, totais em negrito e paginação quando houver listagem de títulos.

### Tema claro, tema escuro e celular
- **Claro e escuro:** 100% tokens semânticos `bokka-*`, sem cores fixas em tela.
- **Documentos exportados (PDF e XLSX):** sempre em papel claro fixo com a identidade visual do Bokka, independente do tema ativo no navegador (padrão já estabelecido em `lib/exportacao.ts:153-154,250-251`).
- **Celular (390 px):** barra de filtros empilhada, KPIs em 1 ou 2 colunas, gráficos em contêiner `min-w-0` sem estouro horizontal, tabelas transformadas em cards empilhados (ou rolagem contida no card) mantendo `scrollWidth === clientWidth`.

### Exportação (reuso e extensões em `lib/exportacao.ts`)
Reaproveitar `useExportacao.ts`, `MenuExportar.tsx` e `lib/exportacao.ts` com 3 pequenas extensões retrocompatíveis:
1. Permitir `tipo: 'moeda' | 'percentual' | 'inteiro'` em `RelatorioTabular.resumoLista` (`lib/exportacao.ts:46`), permitindo que o PDF do DRE exiba Receita Líquida, Despesas, Resultado e Margem (%) no bloco de resumo.
2. Adicionar `estiloLinha?: ('normal' | 'subtotal' | 'destaque' | 'secao')[]` em `RelatorioTabular` para estilizar hierarquia do DRE (títulos de grupo, subtotais em negrito e resultado final destacado) no PDF e no Excel.
3. Adicionar `orientacao?: 'portrait' | 'landscape'` em `RelatorioTabular` (`lib/exportacao.ts:271`) para relatórios com 6 ou mais colunas (Fluxo de caixa com comparativo, Inadimplência detalhada e Produtividade por dentista).
4. **Privacidade:** manter a trava obrigatória de `useExportacao.ts:38-50` (com valores financeiros ocultos pelo olho, nenhum PDF, XLSX ou CSV financeiro pode ser gerado).

---

## 6. Comissão por Dentista (Desenho da Fase 3)

### Mudança de schema
1. **`Dentista.java`:**
   - `BigDecimal percentualComissaoPadrao` (0 a 100, opcional; nulo indica sem comissão configurada).
   - `Boolean recebeComissao` (ou derivado de `percentualComissaoPadrao != null && > 0`).
2. **`Clinica.java` (ou configuração financeira da clínica):**
   - `BaseComissaoEnum baseComissao` (`RECEBIDO_LIQUIDO` como padrão, `RECEBIDO_BRUTO` ou `PRODUZIDO`).
3. **`Procedimento.java`:**
   - `String dentistaId` (opcional para compatibilidade com registros antigos; preenchido automaticamente ao nascer de `Agendamento` e selecionável no formulário de procedimento).
   - `BigDecimal percentualComissaoAplicado` (snapshot opcional do percentual vigente no lançamento, para que alterar o percentual do dentista no futuro não reescreva meses anteriores).
4. **`ContaReceber.java`:**
   - `String dentistaId` (propagado de `Procedimento` ao gerar parcelas; opcional na criação manual).
   - `BigDecimal percentualComissaoAplicado` (propagado de `Procedimento`).
5. **Nova coleção `fechamentos_comissao`:**
   - Campos: `id`, `clinicaId`, `dentistaId`, `dentistaNomeSnapshot`, `periodoInicio`, `periodoFim`, `baseCalculo`, `valorBase`, `valorComissaoBruta`, `valorAjustesEstorno`, `valorFinal`, `status` (`ABERTO`, `FECHADO`, `PAGO`), `contaPagarId` (opcional, vincula o repasse ao Contas a Pagar), `itens[]` (lista de referências `contaReceberId` + `recebimentoId` ou `procedimentoId` já liquidados, impedindo pagar duas vezes o mesmo item), `ajustes[]` (estornos/chargebacks de fechamentos anteriores), `fechadoPorUserId/Nome/Em`, `@Version`.
   - Índice único parcial por `(clinicaId, itens.recebimentoId)` para fechamentos não cancelados (ou trava equivalente de idempotência).

### Base de incidência
- **Padrão recomendado:** **Recebido líquido** (`recebimentos[].valorLiquido ?? valor`, na data do recebimento). Evita pagar comissão sobre inadimplência e compartilha proporcionalmente a taxa de cartão/Asaas com o dentista parceiro, conforme prática predominante em clínicas odontológicas brasileiras.
- **Alternativas suportadas pela mesma estrutura:** Recebido bruto (`recebimentos[].valor`) ou Produzido (`procedimentos` com `status == CONCLUIDO` em `dataRealizacao`).
- **Custos de laboratório/prótese:** fora da primeira entrega da Fase 3 para manter a operação simples (pode entrar como campo opcional `valorCustoLaboratorio` no `Procedimento` numa evolução posterior).

### Efeito de estorno e chargeback na comissão
- **Item ainda não fechado (período em aberto):** estorno total ou chargeback marca `recebimento.estornadoEm != null`, removendo automaticamente o item da apuração aberta; estorno parcial já reduz `recebimento.valorLiquido`, recalculando proporcionalmente a comissão aberta.
- **Item já incluído em fechamento `FECHADO` ou `PAGO`:** o fechamento passado **nunca é editado** (preserva trilha contábil e comprovante pago ao dentista). Quando o webhook registra estorno ou chargeback de um recebimento já liquidado em comissão, o sistema registra automaticamente um **ajuste negativo pendente** (`valorComissaoEstornada`) vinculado ao `dentistaId`, que entra destacado no próximo fechamento em aberto ("Ajuste por estorno/chargeback de período anterior"). Se uma disputa de chargeback for ganha depois, gera crédito compensatório equivalente.
- **Registros históricos sem `dentistaId`:** não recebem atribuição automática retroativa; aparecem agrupados em "Sem dentista vinculado" com aviso orientando revisão manual caso necessário.

---

## 7. Índices, Desempenho e Riscos

### Índices compostos novos (criados de forma idempotente na subida, padrão `ContaReceberIndices.java`)
Hoje o projeto não ativa criação automática de índices e quase todas as coleções possuem apenas `@Indexed` simples em `clinicaId`. Para evitar varredura completa de coleção nas agregações de relatório, criar `RelatorioIndices.java` com:
- `contas_receber`:
  - `(clinicaId, recebimentos.data)` (multikey para faturamento, fluxo de caixa e DRE)
  - `(clinicaId, status, dataPagamento)` (compatibilidade legado)
  - `(clinicaId, status, dataVencimento)` (inadimplência e previsto a receber)
  - Fase 3: `(clinicaId, dentistaId, recebimentos.data)`
- `contas_pagar`:
  - `(clinicaId, status, dataPagamento)` (DRE e saídas realizadas)
  - `(clinicaId, status, dataVencimento)` (saídas previstas)
- `agendamentos`:
  - `(clinicaId, dataHoraInicio, status)` e `(clinicaId, dentistaId, dataHoraInicio)` (produtividade por dentista e retenção)
- `procedimentos` (Fase 2): `(clinicaId, status, dataRealizacao)` e `(clinicaId, createdAt)`
- `pacientes` (Fase 2): `(clinicaId, createdAt)` e `(clinicaId, comoConheceu)`

### Riscos principais e mitigações
1. **Dupla contagem com `$unwind` em `contas_receber.recebimentos[]`:** ao desdobrar `recebimentos`, campos da conta mãe (`valorPago`, `valorTotal`) se repetem em cada elemento. **Mitigação:** separar o cálculo em duas pipelines curtas (ramo de recebimentos ativos e ramo de resíduo legado), somando em `BigDecimal` no Java e testando contas com múltiplas baixas parciais + estornos.
2. **Divergência silenciosa entre módulos:** manter uma única camada de agregação financeira no backend compartilhada entre `ProdutividadeService` e `RelatorioService`, validada por testes automatizados com os mesmos cenários de `lib/caixa.ts` em JVM UTC.
3. **Consultas pesadas em períodos longos:** impor tetos de janela (`DIA` até 2 anos, `MES` até 5 anos) e paginar listas nominais (inadimplência, pacientes inativos).
4. **Sobrecarga de memória no frontend:** o módulo de Relatórios **nunca** deve buscar todas as contas da clínica via `GET /api/contas-receber` para somar no navegador (como a tela Financeiro faz hoje); todos os relatórios vêm agregados do backend.
5. **Promessa comercial desalinhada no site:** sincronizar o ajuste de `bokka-site/planos.html` com o deploy da Fase 1 para eliminar imediatamente a promessa sem selo "Em breve" de rentabilidade exclusiva do Master.

---

## 8. Divisão em Tarefas, Ordem e Critérios de Aceite

### Ordem de execução recomendada

1. **Tarefa 1A (Backend: Base financeira unificada, índices e plano)**
   - Arquivos: `AgregacaoDiariaService.java`, `RelatorioIndices.java` (novo), `PlanoEnum.java`, `PlanoLimiteService.java`, testes de integração em JVM UTC.
   - **Critério de aceite:** `resumirPagamentos()` e `faixaDeAnosPagamentos()` batem ao centavo com `lib/caixa.ts` em baixa parcial, taxa Asaas, estorno parcial, estorno total, chargeback, disputa ganha e conta legada; índices criados sem erro; suíte completa verde.

2. **Tarefa 1B (Backend: Endpoints da Fase 1 e contrato)**
   - Arquivos: `docs/contrato-modulo-relatorios.md` (novo), `dto/RelatorioDTOs.java` (novo), `service/RelatorioService.java` (novo), `controller/RelatorioController.java` (novo), `config/SecurityConfig.java`, `RelatorioIntegracaoTest.java` (novo).
   - **Critério de aceite:** todos os 5 endpoints da Fase 1 implementados; isolamento por `clinicaId` comprovado; permissões (`AUDITORIA_FINANCEIRA`, `AGENDAMENTOS`) e `403 FORA_DO_PLANO` no Start testados; validação de datas/teto; testes de integração e mutação passando.

3. **Tarefa 1C (Frontend: Extensão de exportação, hub e telas da Fase 1)**
   - Arquivos: `lib/exportacao.ts`, `services/relatorioService.ts` (novo), `types/index.ts`, `components/Sidebar.tsx`, `App.tsx`, `pages/relatorios/` (Hub + DRE + FluxoCaixa + Faturamento + Inadimplencia + Produtividade).
   - **Critério de aceite:** `tsc` 0 erros, `build` ok, `oxlint` sem avisos novos, zero `any`, 100% tokens `bokka-*` em claro e escuro, responsivo em 390/1280/1440 px sem rolagem lateral, exportação PDF/XLSX/CSV conferida nos 5 relatórios (com bloqueio quando o olho está oculto), plano Start exibindo `AvisoForaDoPlano` sem disparar 403 indevido.

4. **Tarefa 1D (Site comercial e tela de Assinatura)**
   - Arquivos: `bokka-site/planos.html`, `odonto-clinic-web/src/lib/assinatura.ts` (`recursosDoPlano`), `PlanoAssinaturaDTO`.
   - **Critério de aceite:** tabela comparativa do site e cards de planos dentro do app refletem fielmente os relatórios entregues na Fase 1, sem itens inexistentes marcados como disponíveis.

5. **Tarefas 2A e 2B (Fase 2: Backend + Frontend)**
   - Relatórios de Procedimentos e conversão de orçamentos, Retenção de pacientes, Origem de pacientes e Estoque.

6. **Tarefas 3A e 3B (Fase 3: Schema + Backend + Frontend)**
   - Evolução de `Dentista`, `Procedimento` e `ContaReceber`, criação de `fechamentos_comissao`, endpoints e telas de Comissões e Faturamento por dentista.

---

## 9. Decisões Necessárias do Wilson (6 decisões)

1. **Planos dos relatórios versus o que está anunciado hoje no site (`bokka.com.br/planos`):**
   - O site hoje anuncia "Relatórios de produtividade e rentabilidade" só no Master (sem "Em breve") e "DRE e comissões" no Pro e Master (com "Em breve"), enquanto a decisão de 11/12 coloca relatórios básicos no Start e os avançados no Pro e Master.
   - **Recomendação:** manter a decisão de 11/12 (essenciais no Start; DRE com rentabilidade, fluxo de caixa detalhado, inadimplência avançada e produtividade por dentista no Pro e Master) e corrigir os textos do site na subida da Fase 1.

2. **Fluxo de caixa no plano Start:**
   - O site marca "Fluxo de caixa" fora do Start, mas hoje o gráfico simples de 6 meses já aparece no Financeiro para todos os planos.
   - **Recomendação:** manter o gráfico simples de 6 meses no Financeiro para todos os planos (não retirar de quem já tem) e deixar o relatório completo de Fluxo de Caixa (com filtro de datas, projeção do que falta receber/pagar e comparação) apenas no Pro e Master, ajustando o rótulo do site para "Fluxo de caixa detalhado e projetado".

3. **Regime de apuração do DRE na Fase 1:**
   - O DRE pode mostrar o que entrou e saiu de fato no período (regime de caixa) ou o que venceu/foi lançado (regime de competência).
   - **Recomendação:** lançar o DRE da Fase 1 em **regime de caixa** (identificado claramente como "DRE gerencial por regime de caixa"), garantindo que os números batam exatamente com o Financeiro e o Dashboard.

4. **Permissão de acesso aos relatórios:**
   - Criar uma nova permissão específica "Relatórios" na tela de Usuários ou aproveitar as permissões atuais (`Financeiro` para relatórios financeiros, `Agenda` para produtividade de consultas, `Estoque` para estoque)?
   - **Recomendação:** aproveitar as permissões já existentes na Fase 1, mantendo DRE, faturamento, fluxo de caixa e inadimplência restritos a quem já tem permissão de Financeiro. Isso evita mexer em perfis personalizados já configurados nas clínicas.

5. **Base padrão das comissões de dentistas parceiros (para a Fase 3):**
   - A comissão deve ser calculada sobre o valor recebido líquido (depois que o paciente paga e já sem taxa do Asaas), sobre o recebido bruto ou sobre o valor do procedimento concluído?
   - **Recomendação:** usar **recebido líquido** como padrão (protege o caixa contra inadimplência e taxas), deixando a clínica escolher recebido bruto ou produzido nas configurações se preferir.

6. **Estorno ou chargeback após comissão já paga ao dentista (para a Fase 3):**
   - Quando um paciente estorna ou contesta um pagamento que já entrou em uma comissão paga no mês anterior, o sistema deve lançar o desconto automaticamente no próximo fechamento do dentista ou apenas mostrar um alerta para o dono lançar à mão?
   - **Recomendação:** registrar automaticamente como **linha de ajuste negativo** no próximo fechamento em aberto daquele dentista (sem nunca alterar o fechamento passado já pago), para o dono revisar antes de confirmar o repasse.
