# Contrato: tabela de preços por convênio (fatia 1)

Plano do Arquiteto: tabela de preços por convênio, seções 2 e 4. Esta fatia cobre a tabela no convênio, a cópia entre convênios, o valor sugerido no procedimento e o convênio do procedimento. A fatia 2 (seção 7) cobre as contas a receber do convênio.

Valores da tabela trafegam em **centavos inteiros** (`valorCentavos`). O `valor` do procedimento continua em reais, como hoje. Erros de campo seguem o formato de sempre: `{"mensagem": {"campo": "texto"}}`. Convênio de outra clínica responde 404.

## 1. Tabela no convênio

`GET /api/convenios` e `GET /api/convenios/{id}` passam a trazer, só de leitura:

```json
{
  "tabelaDePrecos": "Tabela 2027 Odonto Sul",
  "tabelaVigenteDesde": "2027-01-01",
  "tabelaValores": [
    { "nomeProcedimento": "PROFILAXIA", "valorCentavos": 8000, "codigoTuss": "81000065" },
    { "nomeProcedimento": "EXTRACAO_SIMPLES", "valorCentavos": 12000, "codigoTuss": null }
  ]
}
```

- `tabelaValores`: na ordem do catálogo de procedimentos; lista vazia quando não há tabela. Procedimento fora da tabela fica com valor livre na ficha.
- `tabelaDePrecos` (texto antigo) continua como nome ou observação da tabela e continua editável no `PUT /api/convenios/{id}`.
- `tabelaValores` e `tabelaVigenteDesde` enviados no `POST` ou no `PUT /api/convenios/{id}` são ignorados: mudam só pelas rotas abaixo.

## 2. `PUT /api/convenios/{id}/tabela-valores`

Permissão: a mesma de editar convênio (`CONVENIOS`). **Substitui** a tabela inteira (lista vazia apaga).

```json
{
  "tabelaVigenteDesde": "2027-01-01",
  "itens": [
    { "nomeProcedimento": "PROFILAXIA", "valorCentavos": 8000, "codigoTuss": "81000065" }
  ]
}
```

- `tabelaVigenteDesde`: opcional (nulo remove), formato AAAA-MM-DD. Erro: "Data inválida. Use o formato AAAA-MM-DD.".
- Erros 400 por posição (`itens[2].valorCentavos`):
  - `itens[i].nomeProcedimento`: "Selecione o procedimento." (ausente ou inválido) e "Já existe um valor para este procedimento na tabela." (repetido);
  - `itens[i].valorCentavos`: "Informe um valor maior que zero e de até R$ 100.000,00." (inteiro de 1 a 10000000);
  - `itens[i].codigoTuss`: "O código TUSS deve ter no máximo 20 caracteres." (opcional; espaços nas pontas são removidos e vazio vira nulo).
- Resposta 200: o convênio completo (formato do `GET`). Convênio inativo ou de outra clínica: 404 "Convênio não encontrado.".

## 3. `POST /api/convenios/{id}/tabela-valores/copiar`

Permissão `CONVENIOS`. Copia os itens (valor e código TUSS) de outro convênio da mesma clínica para este.

```json
{ "convenioOrigemId": "66bb...", "modo": "PREENCHER_VAZIOS" }
```

- `modo`: `PREENCHER_VAZIOS` (só os procedimentos que este convênio ainda não tem) ou `SOBRESCREVER` (os da origem substituem os iguais deste; os que só este tem ficam). Inválido: 400 em `modo`, "Modo de cópia inválido. Informe Preencher vazios ou Sobrescrever.".
- `convenioOrigemId`: ausente, 400 "Selecione o convênio de origem."; igual ao destino, 400 "Selecione um convênio diferente do atual."; inexistente, inativo ou de outra clínica, 404 "Convênio de origem não encontrado.".
- `tabelaVigenteDesde` do destino não muda.
- Resposta 200: o convênio destino completo.

## 4. Convênio no procedimento

`Procedimento` ganha `convenioId` (opcional), lido e gravado em `/api/procedimentos`.

- Validado na clínica: inexistente ou de outra clínica, 400 "Convênio não encontrado." (mesma regra do paciente).
- Convênio inativo não aceita vínculo novo: 400 "Convênio inativo. Selecione um convênio ativo ou reative o cadastro do convênio.". O procedimento que já tinha esse convênio continua com ele e pode ser editado normalmente.
- Na edição, `convenioId` ausente mantém o atual e texto vazio remove (o mesmo padrão de `dentistaId`).
- **Paciente `CONVENIO`**: procedimento criado ou editado sem convênio recebe o convênio do paciente (se ele ainda existir na clínica e estiver ativo; senão, segue sem convênio, sem erro). **`MISTO`** e **`PARTICULAR`**: vale o que vier (vazio é particular).
- **Valor sugerido:** na criação, com `convenioId` e sem `valor` (campo ausente ou nulo), o servidor preenche `valor` com o da tabela (quando o procedimento está nela). `valor` informado sempre vale, inclusive `0` (cortesia): é o retrato do preço, editável, e mudanças futuras na tabela não alteram procedimentos já lançados. A edição nunca recalcula o valor.
- **Valor maior que zero é aceito** em procedimento de convênio (o servidor já aceitava; a tela deixa de esconder o campo).
- **Sem cobrança ao paciente:** procedimento com `convenioId` nunca gera conta do paciente; a conta gerada é a do convênio (seção 7.2). Paciente `CONVENIO` sem convênio no procedimento continua como hoje.

### `GET /api/procedimentos/valor-sugerido?pacienteId=&nomeProcedimento=&convenioId=`

Mesma permissão de leitura de procedimentos. Para a ficha preencher o valor ao selecionar o procedimento.

- `convenioId` opcional: ausente, usa o convênio do paciente (quando `CONVENIO` ou `MISTO`). Convênio do paciente inexistente ou inativo: resposta 200 com todos os campos de convênio e valor nulos.
- `convenioId` informado e inativo: 200 com `convenioId` e `convenioNome` preenchidos e os campos de valor nulos (não aceita lançamento novo).
- Resposta 200: `{ "convenioId": "66aa...", "convenioNome": "Odonto Sul", "nomeProcedimento": "PROFILAXIA", "valorCentavos": 8000, "codigoTuss": "81000065", "tabelaVigenteDesde": "2027-01-01" }`. Sem convênio, ou procedimento fora da tabela: os campos de valor vêm nulos (`convenioId` e `convenioNome` vêm preenchidos quando há convênio).
- Erros: `pacienteId` ausente ou de outra clínica, 404 "Paciente não encontrado."; `nomeProcedimento` ausente ou inválido, 400 em `nomeProcedimento`, "Selecione o procedimento."; `convenioId` de outra clínica, 404 "Convênio não encontrado.".

## 5. Comissões

Nada muda no cálculo. Na base `PRODUZIDO`, o procedimento de convênio concluído com `valor` maior que zero gera comissão percentual sobre `valor`, como qualquer procedimento; o valor fixo (etapa 3) segue igual. Nas bases de recebido, a comissão do convênio só existe quando houver conta recebida (fatia 2).

## 7. Fatia 2: a receber por convênio

Valores das contas em **reais** (como em todo `/api/contas-receber`). Permissão: `AUDITORIA_FINANCEIRA` em todas as rotas desta seção, salvo o prazo no cadastro do convênio (`CONVENIOS`). Conta ou convênio de outra clínica responde 404.

### 7.1 Prazo de recebimento no convênio

`Convenio.prazoRecebimentoDias` (opcional, inteiro de 0 a 365), lido e gravado no `POST` e no `PUT /api/convenios/{id}`. Nulo vale 30 dias. Erro 400 em `prazoRecebimentoDias`: "O prazo de recebimento deve ser de 0 a 365 dias.".

### 7.2 Conta a receber do convênio

`ContaReceber` ganha:

- `convenioId` (opcional): conta paga pela operadora, não pelo paciente. `pacienteId` continua sendo o paciente atendido. No `POST`, validado na clínica (400 "Convênio não encontrado."; inativo, 400 "Convênio inativo. Selecione um convênio ativo ou reative o cadastro do convênio."). No `PUT`, ausente mantém, texto vazio remove e outro id é validado como no `POST`.
- `valorGlosado` (só leitura): o que a operadora deixou de pagar e foi baixado como glosa (7.5). Nulo quando não houve glosa.
- `recebimentos[].loteId` (só leitura): o lote da baixa por convênio; nulo nas baixas comuns.

**Geração automática:** procedimento com `convenioId` e `valor` maior que zero gera **uma** conta do convênio quando fica `CONCLUIDO` (na criação ou na edição), se ainda não tiver conta:

- `valorTotal` = `valor` do procedimento; `formaPagamento` = `CONVENIO`; `tipoPagamento` = `A_VISTA`; parcela única;
- `dataVencimento` = `dataRealizacao` (ou a data atual, se vazia) + prazo do convênio;
- `descricao` = "Procedimento {nome} · {nome do convênio}"; dentista e retrato da comissão copiados do procedimento, como nas contas do particular.

`POST /api/procedimentos/{id}/contas-receber` também passa a gerar a conta do convênio de procedimento com convênio (qualquer situação, exceto cancelado); `dataPrimeiroVencimento` é opcional e, ausente, vale a regra acima. Procedimento sem convênio segue como hoje.

**Sem cobrança ao paciente:**

- `POST /api/financeiro/asaas/cobrancas` com conta de convênio: 400 "Conta a receber de convênio: o pagamento é pelo convênio, sem cobrança ao paciente.".
- A lista de cobranças da ficha (`GET /api/financeiro/asaas/cobrancas/paciente/{pacienteId}`) e o relatório de inadimplência (`GET /api/relatorios/inadimplencia`, inclusive a taxa) deixam de fora as contas de convênio.
- Ao vincular um convênio a uma conta pelo `PUT`, a cobrança Asaas em aberto dela é cancelada.

### 7.3 Filtro

`GET /api/contas-receber?convenioId={id}`: só as contas daquele convênio. Sem o parâmetro, todas, como hoje.

### 7.4 `GET /api/contas-receber/convenios/resumo?de=AAAA-MM-DD&ate=AAAA-MM-DD`

Padrão: do primeiro dia do mês atual até a data atual. Erros 400: `de`/`ate` "Data inválida. Use o formato AAAA-MM-DD."; `ate` "A data final não pode ser anterior à inicial.".

```json
{
  "de": "2026-12-01", "ate": "2026-12-20",
  "convenios": [
    { "convenioId": "66aa...", "convenioNome": "Odonto Sul", "ativo": true,
      "emAberto": 1200.00, "vencido": 300.00, "contasEmAberto": 9,
      "recebidoNoPeriodo": 850.00, "glosadoNoPeriodo": 40.00 }
  ],
  "totais": { "emAberto": 1200.00, "vencido": 300.00, "contasEmAberto": 9, "recebidoNoPeriodo": 850.00, "glosadoNoPeriodo": 40.00 }
}
```

- `emAberto`: saldo das contas pendentes ou atrasadas (inclui o vencido). `vencido`: parte do `emAberto` com vencimento anterior à data atual.
- `recebidoNoPeriodo`: recebimentos não estornados com `data` no período. `glosadoNoPeriodo`: `valorGlosado` das contas quitadas no período.
- Aparecem os convênios com algum valor diferente de zero, do maior `emAberto` para o menor (empate: nome).

### 7.5 `POST /api/contas-receber/convenios/{convenioId}/baixa-lote`

Registra o pagamento da operadora para várias contas do convênio de uma vez (convênio inativo também aceita).

```json
{
  "data": "2026-12-15",
  "formaPagamento": "TRANSFERENCIA",
  "valorTotal": 150.00,
  "itens": [
    { "contaReceberId": "6650...", "valor": 80.00 },
    { "contaReceberId": "6651...", "valor": 70.00, "glosarDiferenca": true }
  ]
}
```

- `data`: opcional (padrão: data atual); não pode ser posterior à data atual. Erro em `data`: "A data do recebimento não pode ser posterior à data atual.".
- `formaPagamento`: obrigatória, mesmos valores da baixa manual. Erros: "Informe a forma de pagamento usada." e "Forma de pagamento inválida.".
- `itens`: de 1 a 200. Erro em `itens`: "Selecione ao menos uma conta." ou "Selecione no máximo 200 contas por lote.".
- `itens[i].contaReceberId`: conta do convênio, da clínica, pendente ou atrasada. Erros: "Conta a receber não encontrada neste convênio.", "Conta repetida no lote.", "Esta conta a receber já está paga.", "Esta conta a receber está cancelada.".
- `itens[i].valor`: de 0 até o saldo, com no máximo duas casas decimais ("Informe o valor com no máximo duas casas decimais."). Erros: "Informe o valor recebido.", "O valor recebido não pode passar o saldo em aberto (R$ 70,00).", e zero sem glosa: "Informe um valor maior que zero ou marque a glosa da diferença.".
- `itens[i].glosarDiferenca` (opcional, padrão `false`): `true` quita a conta e registra o que faltou (saldo menos `valor`) em `valorGlosado`; `false` deixa o restante em aberto (pagamento parcial).
- `valorTotal`: obrigatório, com no máximo duas casas decimais, igual à soma dos `valor` dos itens. Erro: "O valor total do lote (R$ 150,00) não confere com a soma das contas (R$ 140,00).".
- Cada valor maior que zero vira um recebimento `MANUAL` da conta, com a forma e a data do lote e o mesmo `loteId`. Tudo é validado antes de gravar: com qualquer erro, nada é gravado.
- Resposta 200: `{ "loteId", "convenioId", "data", "formaPagamento", "valorTotal", "valorGlosado", "contas": [conta completa, ...] }`.
- 409 "Uma das contas do lote foi alterada por outra operação. Atualize os dados e tente novamente." só se uma conta mudar entre a validação e a gravação e deixar de aceitar o valor (inclusive se sair do convênio). Nesse caso o lote inteiro é desfeito: as contas já gravadas voltam ao estado anterior (recebimento do lote retirado, valor pago, situação, data de pagamento e glosa restaurados). Tudo ou nada.

### 7.6 Reflexos

Caixa, DRE, fluxo de caixa, faturamento por dentista e comissões nas bases de recebido usam os recebimentos gravados pela baixa, como qualquer baixa manual: a regra do caixa não muda. A glosa não é recebimento: não entra no caixa nem na comissão. Na base `PRODUZIDO`, a comissão continua sobre o valor do procedimento. O saldo em aberto das contas de convênio continua na previsão do fluxo de caixa.

## 8. Tabela de preços particular da clínica (fatia 3)

Mesma estrutura e mesmas validações da tabela do convênio (seção 2), guardada na clínica.

- `GET /api/clinica/tabela-valores-particular` (permissão `PROCEDIMENTOS` ou `ODONTOGRAMA`): `{ "tabelaVigenteDesde": "2027-01-01", "itens": [{ "nomeProcedimento", "valorCentavos", "codigoTuss" }] }`; sem tabela, `itens: []` e vigência nula.
- `PUT /api/clinica/tabela-valores-particular` (permissão `PROCEDIMENTOS` e perfil proprietário ou sócio): corpo e erros iguais aos do `PUT /api/convenios/{id}/tabela-valores` (`itens[i].campo`, `tabelaVigenteDesde`); substitui a tabela inteira (lista vazia apaga). Outro perfil: 403 "Somente o proprietário ou sócio pode alterar a tabela de preços particular.". Resposta 200: a tabela, no formato do `GET`.
- `GET /api/procedimentos/valor-sugerido` ganha `origem`: `CONVENIO` (valor da tabela do convênio), `PARTICULAR` (valor da tabela particular) ou nulo (sem valor sugerido). Sem convênio (paciente particular, convênio do paciente inexistente ou inativo) usa a tabela particular. Novo parâmetro opcional `particular=true`: ignora o convênio (paciente `MISTO` lançando como particular). Com convênio, procedimento fora da tabela dele não cai na particular (valor nulo).
- Criação do procedimento sem convênio e sem `valor` (ausente ou nulo): o servidor usa o valor da tabela particular. `valor` informado sempre vale, inclusive `0`; retrato congelado, como no convênio.

## 9. Reajuste em lote e histórico de vigências (fatia 3)

Vale para a tabela de cada convênio e para a tabela particular, com as permissões de quem já edita cada uma (convênio: `CONVENIOS`; particular: `PROCEDIMENTOS` e proprietário ou sócio, 403 com a mensagem da seção 8).

### 9.1 Reajuste: `POST /api/convenios/{id}/tabela-valores/reajuste` e `POST /api/clinica/tabela-valores-particular/reajuste`

```json
{ "percentual": 7.5, "especialidade": "ORTODONTIA", "tabelaVigenteDesde": "2027-07-01", "simular": false }
```

- `percentual`: de -50 a 100, diferente de zero, até 2 casas. Erro em `percentual`: "Informe um percentual diferente de zero, entre -50% e 100%, com até 2 casas decimais.".
- `especialidade`: opcional (ausente: todos os itens). Valores de `EspecialidadeEnum`. Inválida: "Selecione a especialidade."; sem itens dela na tabela: "A tabela não tem procedimentos desta especialidade.". Tabela vazia: 400 em `percentual`, "A tabela não tem valores para reajustar.".
- Novo valor: `valorCentavos × (1 + percentual/100)`, arredondado ao centavo (metade para cima), mínimo 1 centavo. Acima de R$ 100.000,00: 400 em `percentual`, "O reajuste deixaria algum valor acima de R$ 100.000,00.". Código TUSS não muda.
- `tabelaVigenteDesde`: opcional; ausente mantém a vigência atual. Formato inválido: erro da seção 2.
- `simular: true`: devolve o resultado sem gravar (para a prévia). A resposta traz também `itensAlterados` (quantos valores mudaram).
- Resposta 200: convênio: o convênio completo mais `itensAlterados`; particular: a tabela (formato do `GET`) mais `itensAlterados`. Envelope: `{ "itensAlterados": 12, "convenio": {...} }` ou `{ "itensAlterados": 12, "tabela": {...} }`.

### 9.2 Histórico de vigências

- Ao gravar a tabela (`PUT`, cópia ou reajuste) com `tabelaVigenteDesde` **posterior** à vigência atual (ou havendo itens sem vigência), a versão anterior é guardada com `vigenteAte` = véspera da nova vigência. Mesma data, data anterior ou sem data: é correção da versão atual e não gera histórico. Tabela atual vazia não gera histórico.
- A cópia (`POST .../copiar`) ganha `tabelaVigenteDesde` opcional: informado, muda a vigência do destino (ausente, continua como antes).
- Ficam guardadas as últimas 24 versões de cada tabela; as mais antigas são removidas.
- Autor: cada gravação registra quem alterou e quando (`tabelaAlteradaPor`, nome; `tabelaAlteradaEm`), que vêm no `GET` do convênio e da tabela particular e passam para a versão guardada. Tabela gravada antes desta fatia: autor nulo.
- `GET /api/convenios/{id}/tabela-valores/historico` e `GET /api/clinica/tabela-valores-particular/historico` (permissões de leitura da tabela): lista da mais nova para a mais antiga, `[{ "id", "vigenteDesde", "vigenteAte", "quantidadeItens", "alteradaPor", "alteradaEm" }]`.
- `GET .../historico/{versaoId}`: o mesmo resumo mais `itens` (formato da seção 1), só leitura. Versão de outra tabela ou clínica: 404 "Versão da tabela não encontrada.".
- Procedimentos já lançados não mudam (retrato congelado); o valor sugerido vem sempre da tabela atual.
- O histórico do convênio continua consultável depois que o convênio é desativado (reajuste e gravação, não: 404).

### 9.3 Gravação simultânea

`PUT`, cópia e reajuste (convênio e particular) só gravam se a tabela não foi gravada por outra pessoa depois da leitura (condição em `tabelaAlteradaEm`). Senão: 409 `{"mensagem": "Não foi possível salvar: a tabela foi alterada por outra pessoa. Atualize a página e tente novamente."}`, sem gravar nada nem gerar histórico.

## 10. Permissão `TABELA_PRECOS`

Controla **alterar** as duas tabelas (mesmo padrão de `EMITIR_NOTA_FISCAL`):

| Rota | Antes | Agora |
|---|---|---|
| `PUT /api/convenios/{id}/tabela-valores`, `POST .../copiar`, `POST .../reajuste` | `CONVENIOS` | `TABELA_PRECOS` |
| `PUT /api/clinica/tabela-valores-particular`, `POST .../reajuste` | `PROCEDIMENTOS` + proprietário ou sócio | `TABELA_PRECOS` (sem a exigência de proprietário ou sócio) |
| `GET /api/clinica/tabela-valores-particular` e `.../historico(/{versaoId})` | `PROCEDIMENTOS` ou `ODONTOGRAMA` | o mesmo ou `TABELA_PRECOS` |
| `GET /api/convenios/{id}/tabela-valores/historico(/{versaoId})` | `CONVENIOS` | `CONVENIOS` ou `TABELA_PRECOS` |
| `GET /api/convenios` e `GET /api/convenios/{id}` | `CONVENIOS`, `PACIENTES` (e `AGENDAMENTOS` no detalhe) | o mesmo ou `TABELA_PRECOS` (quem altera a tabela precisa ver o convênio) |
| `GET /api/procedimentos/valor-sugerido` | sem mudança | sem mudança |

- Sem a permissão: 403 padrão `{"mensagem": "Sem permissão para acessar este recurso."}`.
- Padrão por cargo: proprietário e sócio (todas), administrador e financeiro. Recepcionista mantém `CONVENIOS` (cadastro e leitura) sem `TABELA_PRECOS`. O proprietário concede ou retira em Usuários e permissões.
- Usuários existentes: sem lista personalizada, seguem o padrão do cargo e passam a ter a permissão (ou não) sem nenhuma alteração de dados. Com lista personalizada gravada, não ganham sozinhos; o dono concede na tela. Nenhum dado de produção é alterado na subida.
- Efeito colateral: administrador com lista personalizada que hoje edita a tabela do convênio (por `CONVENIOS`) deixa de editar até o dono conceder `TABELA_PRECOS`.

## 6. Compatibilidade

Nada é migrado. Convênio sem tabela responde `tabelaValores: []`; procedimento antigo tem `convenioId` nulo.
