# Contrato: NFS-e pelo Asaas da clínica

Plano completo: nota "plano-nfse-asaas". Decisões aprovadas pelo Wilson:
- emissão manual por botão;
- planos Pro e Master;
- certificado A1 e senha da prefeitura só no painel do Asaas;
- nota avulsa para recebimento manual;
- permissão `EMITIR_NOTA_FISCAL`;
- estorno ou chargeback depois da nota autorizada só gera alerta.

Este documento fecha o contrato antes do código. A Fase 1 implementa as seções 1 a 4. A seção 5 é o contrato da Fase 2 e ainda não existe no código.

Fonte: documentação oficial da API v3 do Asaas, lida em 13/12/2026. As páginas estão listadas no fim. O que só o sandbox confirma está marcado como **[confirmar no sandbox]**.

---

## 1. API do Bokka (Fase 1)

### Regras comuns
- **Quem acessa:** só proprietário e sócio (`temAcessoTotal`). Os demais cargos recebem 403 com "Somente o proprietário ou sócio pode configurar a emissão de notas fiscais.", mesmo que tenham `EMITIR_NOTA_FISCAL`.
- **Plano:** só Pro e Master (`PlanoEnum.notaFiscal()`, mesma régua de `asaasFinanceiro()`).
  - No Start, toda rota `/api/financeiro/asaas/fiscal/**` responde 403 com `codigo: "FORA_DO_PLANO"`.
  - Teste grátis e cortesia não têm trava, como no resto do sistema.
- **Clínica:** a clínica é sempre a do usuário logado. As rotas não recebem id, então não existe forma de pedir a configuração de outra clínica.
- **Fora do Bokka:** o Bokka nunca recebe nem guarda certificado, senha, usuário ou token da prefeitura. Nenhuma rota aceita esses campos.

### GET `/api/financeiro/asaas/fiscal`
Situação fiscal lida no Asaas agora, mais os padrões guardados no Bokka. As duas consultas ao Asaas rodam em paralelo, com o prazo `asaas-financeiro.consulta-timeout-ms`. Nunca dá erro por causa do Asaas: o que não deu para ler volta `null`, com `asaasRespondeu: false`.

```json
{
  "asaasConectado": true,
  "asaasRespondeu": true,
  "contaPessoaJuridica": true,
  "municipioIntegrado": true,
  "dadosFiscaisConfigurados": true,
  "credencialPrefeituraEnviada": true,
  "tipoAutenticacao": "CERTIFICATE",
  "suportaCancelamento": true,
  "simplesNacional": true,
  "regimeSimplesNacional": "ME_EPP",
  "ajudaCodigoServico": "texto do Asaas ou null",
  "padroes": { "...": "ver PUT; null se nunca salvou" },
  "aptaParaEmitir": true,
  "aviso": null
}
```

- `asaasConectado: false`: a conta Asaas não está conectada, ou está conectada com a chave recusada. Os campos do Asaas voltam `null`, `padroes` volta normalmente e `aviso` explica o que fazer.
- `contaPessoaJuridica` (booleano ou `null`):
  - `true` se `municipalOptions` respondeu (só existe para conta de pessoa jurídica);
  - `false` se o Asaas respondeu `invalid_person_type` (em `municipalOptions` ou em `fiscalInfo`). Nesse caso: `asaasRespondeu: true`, `municipioIntegrado: null`, demais campos do Asaas `null`, `aptaParaEmitir: false` e `aviso`: "A emissão de notas fiscais exige uma conta Asaas de pessoa jurídica (CNPJ). A conta conectada é de pessoa física.";
  - `null` se não deu para saber (Asaas fora, sem conexão, chave recusada ou sem permissão).
- `municipioIntegrado`: `true` se `municipalOptions` respondeu; `false` se o Asaas recusou (4xx que não seja `invalid_person_type`); `null` se não deu para saber.
- `dadosFiscaisConfigurados`: `true` se `GET /fiscalInfo` respondeu 200; `false` se respondeu 404 (conta sem informações fiscais); `null` se não deu para saber.
- `credencialPrefeituraEnviada`: `certificateSent`, `passwordSent` ou `accessTokenSent` vale `true`. Só o indicador; o Bokka nunca vê a credencial.
- `simplesNacional`: `true` para `simpleNationalType` em `MEI`, `ME_EPP` ou `PENDING`; `false` para `NOT_OPTANT`. Sem `simpleNationalType`, usa o campo antigo `simplesNacional`.
- `aptaParaEmitir`: todas estas condições valem `true`:
  - conectado;
  - município integrado;
  - dados fiscais configurados;
  - credencial da prefeitura enviada, quando o município exige alguma (`tipoAutenticacao` preenchido). Sem ela, o `aviso` pede para enviar a credencial no painel do Asaas. **[confirmar no sandbox]**
  - padrões completos (serviço municipal e descrição).
- Chave recusada pelo Asaas (401): a conexão passa a `ERRO_AUTH`, como nas cobranças, e o `aviso` pede para conectar de novo.
- Quando o Asaas respondeu, o `suportaCancelamento` lido é gravado nos padrões, se eles existirem. A Fase 2 usa esse valor para liberar o botão "Cancelar nota".

### PUT `/api/financeiro/asaas/fiscal`
Grava os padrões de emissão da clínica, um documento por clínica. Não chama o Asaas e não exige a conta conectada.

```json
{
  "servicoMunicipalId": "3544",
  "servicoMunicipalCodigo": null,
  "servicoMunicipalNome": "4.12 - Odontologia",
  "iss": 2.00,
  "pis": 0, "cofins": 0, "csll": 0, "inss": 0, "ir": 0,
  "reterIss": false,
  "descricaoPadrao": "Prestação de serviços odontológicos"
}
```

**Validação** (400 com o erro no campo):
- **Serviço municipal:** exige `servicoMunicipalId`, da lista do Asaas, ou `servicoMunicipalCodigo`, informado à mão no Portal Nacional.
  - `servicoMunicipalId`: até 40 caracteres, só letras, números, `_` e `-`.
  - `servicoMunicipalCodigo`: até 30 caracteres, só letras, números, `.`, `/` e `-`.
  - `servicoMunicipalNome`: obrigatório, até 300 caracteres. O Asaas exige `municipalServiceName` na nota.
- **Alíquotas, em percentual:**
  - `iss`: obrigatório, de 0 a 5. O ISS máximo é 5% (LC 116/2003, art. 8º, II).
  - `pis`, `cofins`, `csll`, `inss` e `ir`: de 0 a 100, com até 4 casas decimais. Vazio vira 0.
- `reterIss`: obrigatório.
- **`descricaoPadrao`** (LGPD):
  - vazia vira "Prestação de serviços odontológicos";
  - até 500 caracteres;
  - é recusada se citar procedimento, dente, face ou diagnóstico (ex.: "restauração", "canal", "implante", "dente 36", "oclusal", "cárie");
  - também é recusada se tiver número de documento (11 dígitos ou mais).
- Campos desconhecidos são ignorados. Não existe campo para certificado ou senha.

**Resposta 200:** os padrões gravados, com estes campos a mais:
- `suportaCancelamento`;
- `atualizadoPorNome`;
- `atualizadoEm`.

### GET `/api/financeiro/asaas/fiscal/servicos?busca=&pagina=0&tamanho=20`
Serviços municipais da prefeitura da conta (`GET /v3/fiscalInfo/services`), paginados.
- **Parâmetros:**
  - `busca`: até 100 caracteres;
  - `pagina`: a partir de 0;
  - `tamanho`: de 1 a 100.
- **Conta:** exige a conta conectada. Sem conexão, responde 409 com a orientação.

```json
{
  "servicos": [{ "id": "3544", "descricao": "4.12 - Odontologia", "aliquotaIss": 2.0 }],
  "temMais": false, "total": 1, "pagina": 0, "tamanho": 20,
  "listaDisponivel": true,
  "orientacao": null
}
```

- **Portal Nacional, ou município sem lista:** `listaDisponivel: false` e `orientacao` pede para informar código e nome do serviço à mão (`servicoMunicipalCodigo` e `servicoMunicipalNome` no PUT). Isso acontece em 2 casos:
  - o Asaas recusa a listagem com um 4xx que não é da chave;
  - a busca sem filtro volta vazia.
- **Asaas fora do ar** (rede, 429, 5xx): 503 "O Asaas não respondeu. Tente novamente em alguns minutos."
- **Chave recusada** (401): 409 com o aviso de reconectar, e a conexão vira `ERRO_AUTH`.
- **Chave sem permissão fiscal** (403): 409 com `MSG_SEM_PERMISSAO_FISCAL`. A conexão continua valendo para as cobranças.

---

## 2. Coleção `asaas_configuracao_fiscal` (Fase 1)

Um documento por clínica, com índice único `clinica_unique` em `clinicaId`, criado na subida por `AsaasFinanceiroIndices`.

| Campo | Tipo | Observação |
|---|---|---|
| `clinicaId` | string | sempre do usuário logado |
| `versao` | long | `@Version` (concorrência otimista) |
| `servicoMunicipalId` / `servicoMunicipalCodigo` / `servicoMunicipalNome` | string | id da lista **ou** código manual |
| `iss`, `pis`, `cofins`, `csll`, `inss`, `ir` | decimal | percentuais |
| `reterIss` | boolean | |
| `descricaoPadrao` | string | texto administrativo, sem dado clínico |
| `suportaCancelamento` | boolean | último valor lido do Asaas |
| `atualizadoPorUserId`, `atualizadoPorNome`, `createdAt`, `updatedAt` | | auditoria |

---

## 3. Cliente do Asaas (Fase 1)

### `GET /v3/fiscalInfo/` (`informacoesFiscais`)
- **200:** campos lidos:
  - `simpleNationalType` (`NOT_OPTANT` | `MEI` | `ME_EPP` | `PENDING`);
  - `simplesNacional`, campo antigo;
  - `certificateSent`, `passwordSent`, `accessTokenSent`;
  - `municipalInscription`, só para saber se está preenchido, sem guardar nem devolver.
- **404:** a conta não tem informações fiscais. O cliente devolve `null`, sem erro. **[confirmar no sandbox o corpo do 404]**
- **Ignorados de propósito:** `username`, `email`, `rpsSerie`, `rpsNumber` e o restante. Nada é guardado.

### `GET /v3/fiscalInfo/municipalOptions` (`opcoesMunicipais`, já existia)
- Passa a ler também `usesSpecialTaxRegimes` e `municipalServiceCodeHelp`, que pode ser nulo.
- Os demais campos `*Help` são ignorados.

### `GET /v3/fiscalInfo/services?description=&offset=&limit=` (`servicosMunicipais`)
- **Resposta:** `{ object, hasMore, totalCount, limit, offset, data: [{ id, description, issTax }] }`, com `limit` de no máximo 100.
- **Portal Nacional:** o Asaas diz que essas contas "não utilizam esta listagem" e devem enviar `municipalServiceCode`.
- **[confirmar no sandbox]** O que a listagem devolve numa conta do Portal Nacional: lista vazia ou 4xx. Os dois casos já levam a `listaDisponivel: false`.
- **Confirmado no sandbox pelo QA:** `issTax` vem em percentual inteiro (por exemplo, 5 = 5%).

### Endereço do cliente (`NovoCliente` e `corpoCliente`)
- **Campos enviados**, quando o paciente tem o dado:
  - `postalCode`: só os 8 dígitos do CEP;
  - `address`: logradouro;
  - `addressNumber`: número;
  - `complement`: até 255 caracteres;
  - `province`: bairro.
- **Cidade:** o Asaas não recebe cidade no cliente; ele a deduz do CEP.
- **Cliente que já existia** na conta da clínica (`criadoPeloBokka == false`): nunca é atualizado, como antes. A Fase 2 orienta a completar o endereço no painel do Asaas se a nota for recusada por isso.
- **Proteção da cobrança:** se o Asaas recusar o cliente novo por causa do endereço (4xx), o Bokka cria de novo sem endereço. Assim um CEP inexistente não impede a cobrança de sair. A nota fiscal, na Fase 2, valida o endereço antes de emitir.
- **Log:** o `toString` de `NovoCliente` continua sem CPF, e-mail, telefone ou endereço.

---

## 4. Permissão, plano e índices (Fase 1)

- **`PermissaoEnum.EMITIR_NOTA_FISCAL`:** padrão em proprietário e sócio (todas as permissões), administrador e financeiro.
  - Na Fase 1 ainda não abre nenhuma rota; a configuração é só do dono.
  - Usuário com lista personalizada já gravada não ganha a permissão sozinho; o dono a concede na tela de usuários.
- **`PlanoEnum.notaFiscal()`:** Pro e Master. `PlanoLimiteService` bloqueia `/api/financeiro/asaas/fiscal/**` no Start com a mensagem "A emissão de notas fiscais pelo Asaas faz parte do plano Pro. Mude de plano para usar este recurso."
- **`AsaasFinanceiroIndices`:** passa a criar o índice de `asaas_configuracao_fiscal`. A Fase 2 acrescenta o de `asaas_notas_fiscais`.

---

## 5. Fase 2: emissão, consulta e cancelamento

### Estados (`StatusNotaFiscalAsaasEnum`, já criado na Fase 1)
| Bokka | Asaas | Ativa (bloqueia outra nota na mesma conta) |
|---|---|---|
| `CRIANDO` | reserva antes do POST | sim |
| `INCERTA` | POST sem resposta: procurar antes de repetir | sim |
| `AGENDADA` | `SCHEDULED` | sim |
| `SINCRONIZADA` | evento `INVOICE_SYNCHRONIZED` (enviada à prefeitura) | sim |
| `AUTORIZADA` | `AUTHORIZED` | sim |
| `CANCELANDO` | `PROCESSING_CANCELLATION` | sim |
| `CANCELAMENTO_RECUSADO` | `CANCELLATION_DENIED` | sim (a nota continua valendo) |
| `CANCELADA` | `CANCELED` | não |
| `ERRO` | `ERROR` | não (libera nova tentativa) |

O `status` da nota no Asaas lista só `SCHEDULED`, `AUTHORIZED`, `PROCESSING_CANCELLATION`, `CANCELED`, `CANCELLATION_DENIED` e `ERROR`. `SYNCHRONIZED` aparece apenas como evento. **[confirmar no sandbox]**

### Origem (`OrigemNotaFiscalAsaasEnum`, já criado)
- `COBRANCA_ASAAS`: `payment` = `asaasPaymentId`.
- `AVULSA`: `customer` = `asaasCustomerId`, sem `payment`.

### `POST /v3/invoices` (agendar)
- **Obrigatórios no Asaas:** `serviceDescription`, `observations`, `value`, `deductions`, `effectiveDate`, `municipalServiceName` e `taxes`.
- **Origem:** é preciso informar também `payment` ou `customer`.
- **Serviço:** `municipalServiceId` para serviço da lista, ou `municipalServiceCode` para o Portal Nacional, nunca os dois.
- **`taxes`:** `retainIss`, `iss`, `pis`, `cofins`, `csll`, `inss` e `ir` são obrigatórios.
  - Para quem é do Simples Nacional, o Asaas não aceita PIS, COFINS e CSLL. **[confirmar no sandbox se basta enviar 0]**
  - `pisCofinsTaxStatus` é exigido fora do Simples. **[confirmar no sandbox]**
- **Não enviar:** `pisCofinsRetentionType`, que está obsoleto.
- `externalReference`: id da nota no Bokka (não o da conta, porque a conta pode ter outra nota depois de um cancelamento ou erro). É a chave para achar a nota órfã.
- `updatePayment`: nunca `true`, para não alterar a cobrança.
- `observations`: obrigatório na documentação do Asaas; o Bokka envia texto vazio. **[confirmar no sandbox se o Asaas aceita vazio]**
- **Resposta:**
  - `id` (`inv_...`), `status`, `statusDescription`;
  - `pdfUrl`, `xmlUrl`, `number`, `validationCode`;
  - `rpsSerie`, `rpsNumber` (texto), `value`, `effectiveDate`, `payment`, `customer`.

### Demais chamadas da Fase 2
- `POST /v3/invoices/{id}/authorize`: emitir já. **[confirmar no sandbox se é necessária com `effectiveDate` = hoje]**
- `POST /v3/invoices/{id}/cancel`: só `AUTORIZADA` com `suportaCancelamento == true`.
- `GET /v3/invoices/{id}`: botão "Atualizar situação" e retomada de `INCERTA`.

### Webhook `INVOICE_*` (mesmo webhook das cobranças, sem criar outro)
- **Eventos:**
  - `INVOICE_CREATED`, `INVOICE_UPDATED`, `INVOICE_SYNCHRONIZED`, `INVOICE_AUTHORIZED`;
  - `INVOICE_PROCESSING_CANCELLATION`, `INVOICE_CANCELED`, `INVOICE_CANCELLATION_DENIED`, `INVOICE_ERROR`.
- **Corpo:**
  - campos de topo: `id` (`evt_...`, usado para idempotência), `event`, `dateCreated`, `account` e `invoice`;
  - dentro de `invoice`: os mesmos campos da resposta da nota. O exemplo do webhook não mostra `municipalServiceId`.
- **Entrega:** pelo menos uma vez. Campos novos podem aparecer e devem ser ignorados.
- **Encaixe no código:**
  - os 8 eventos entram em `EVENTOS_WEBHOOK`, e a migração automática (`PUT /v3/webhooks/{id}`) atualiza as clínicas já conectadas. **Confirmado no sandbox pelo QA:** o `PUT` aceitou os 20 eventos (12 `PAYMENT_*` e 8 `INVOICE_*`);
  - o controller lê `json.get("invoice")` para `INVOICE_*`.
- **Log:** nunca registrar o corpo, `statusDescription` sem `DadosPessoais.semDocumentos`, CPF ou endereço.

### Erros
- 4xx do Asaas viram 400 com as descrições do Asaas sem documentos.
- Rede, 429 e 5xx viram 503.
- 401 marca a conexão como `ERRO_AUTH` e responde 409.
- 403 responde 409 "A chave de API conectada não tem permissão para emitir notas fiscais. Crie no Asaas uma chave com permissão para notas fiscais e reconecte a conta." e não derruba a conexão.

### API do Bokka (`AsaasNotaFiscalController`)
Todas as rotas exigem `EMITIR_NOTA_FISCAL` (proprietário, sócio, administrador e financeiro por padrão) e plano Pro ou Master (no Start, 403 com `codigo: "FORA_DO_PLANO"`). Nota ou conta de outra clínica responde 404.

| Método | Rota | O que faz |
|---|---|---|
| POST | `/api/financeiro/asaas/notas` | Emite a nota da conta. Corpo: `contaReceberId`, `valor` (opcional, padrão = recebido), `descricao` (opcional, padrão = descrição da configuração) |
| GET | `/api/financeiro/asaas/notas?pacienteId=&contaReceberId=&de=&ate=&pagina=0&tamanho=20` | Lista da clínica, mais recente primeiro. `de` e `ate` filtram a data de competência. `pagina` de 0 a 10.000, `tamanho` de 1 a 100 |
| GET | `/api/financeiro/asaas/notas/conta/{contaReceberId}` | Notas da conta e a prévia da próxima: `valorRecebido`, `origem`, `bloqueio` (motivo quando não dá para emitir), `aptaParaEmitir`, `avisoEmissao` e `descricaoPadrao` |
| GET | `/api/financeiro/asaas/notas?contaReceberIds=` | Uma nota por conta (a ativa ou a mais recente), até 200 contas |
| GET | `/api/financeiro/asaas/notas/{id}` | Uma nota |
| POST | `/api/financeiro/asaas/notas/{id}/atualizar` | Botão "Atualizar situação": lê a nota no Asaas; nota agendada é autorizada de novo |
| POST | `/api/financeiro/asaas/notas/{id}/cancelar` | Pede o cancelamento à prefeitura |

**Aptidão para quem emite (`GET /notas/conta/{contaReceberId}`):** a resposta (`NotasDaContaResponse`) traz `contaReceberId`, `valorRecebido`, `origem`, `bloqueio`, `aptaParaEmitir`, `avisoEmissao`, `descricaoPadrao` e `notas`.
- `aptaParaEmitir` e `avisoEmissao` só são calculados quando a conta pode emitir: `bloqueio` nulo e nenhuma nota ativa na conta. Nos demais casos (nota em andamento, autorizada, conta bloqueada), os dois vêm `null` e o Asaas não é consultado. Assim, o polling de 15 segundos de uma nota em andamento nunca chama o Asaas.
- `descricaoPadrao` (texto, nunca nulo): a descrição padrão da configuração fiscal da clínica, ou "Prestação de serviços odontológicos" quando ela não existe ou está vazia. É o texto que vai na nota se o usuário não digitar outro.
- `aptaParaEmitir` (booleano ou `null`):
  - `true`: a clínica está apta (mesma regra do `aptaParaEmitir` da situação fiscal), e `avisoEmissao` vem `null`;
  - `false` com conta de pessoa física: `avisoEmissao` = "A emissão de notas fiscais exige uma conta Asaas de pessoa jurídica (CNPJ). A conta conectada é de pessoa física.";
  - `false` nos demais casos (sem conexão, chave recusada, município não integrado, dados fiscais ou credencial pendentes, padrões incompletos). `avisoEmissao`: "A emissão de notas fiscais ainda não está liberada para a clínica. Peça ao proprietário ou sócio para concluir a configuração fiscal.";
  - `null`: o Asaas não respondeu. `avisoEmissao`: "Não foi possível confirmar no Asaas se a clínica está apta a emitir notas fiscais. Tente novamente em alguns minutos."
- Nunca traz dados da configuração (serviço, alíquotas, credencial). A situação completa continua só para proprietário e sócio em `GET /fiscal`.
- Cache por clínica, em memória: resultado confirmado vale 5 minutos; sem resposta do Asaas, 30 segundos. Pedidos simultâneos da mesma clínica esperam uma única consulta.
- O cache é apagado (`invalidarAptidao`) ao salvar os padrões, ao conectar e ao desconectar a conta Asaas (no `finally`, como o saldo) e quando a chave é marcada `ERRO_AUTH` (evento `ChaveAsaasRecusadaEvento`, publicado em `marcarChaveRecusada`). O "Verificar novamente" do gestor (`GET /fiscal`) grava o resultado novo.
- Por que nesta rota e não em uma `GET /notas/apta` separada: o Frontend já chama esta rota antes de mostrar o botão de emitir, e ela já tem a permissão `EMITIR_NOTA_FISCAL`, a trava de plano e o filtro por clínica. Com o cache, chamar a rota em várias contas seguidas não multiplica as chamadas ao Asaas.

**Várias contas de uma vez (`GET /notas?contaReceberIds=id1,id2,...`):** para o selo da lista de contas a receber.
- `contaReceberIds`: ids separados por vírgula. Espaços são ignorados e ids repetidos contam uma vez. No máximo 200 contas; acima disso, 400 no campo `contaReceberIds` com "Informe no máximo 200 contas.". Lista vazia: 400 "Informe ao menos uma conta.". Id com mais de 64 caracteres: 400 "Identificador de conta inválido.".
- Não combina com `pacienteId`, `contaReceberId`, `de` ou `ate`: 400 no campo `contaReceberIds`. `pagina` e `tamanho` são ignorados.
- Filtro sempre por `clinicaId` com `$in`: id de conta de outra clínica não traz nada.
- Resposta: o mesmo `PaginaNotasResponse` da listagem, com **uma nota por conta**: a nota ativa da conta (só pode haver uma) ou, sem ativa, a mais recente (por exemplo, cancelada ou com erro). Conta sem nota não aparece. `notas` vem da mais recente para a mais antiga; `total` = quantidade de notas devolvidas; `pagina` = 0; `tamanho` = `total`.

```json
{ "notas": [ { "id": "...", "contaReceberId": "...", "status": "AUTORIZADA", "...": "demais campos de NotaFiscalResponse" } ],
  "total": 1, "pagina": 0, "tamanho": 1 }
```

**Resposta da nota (`NotaFiscalResponse`):** `id`, `contaReceberId`, `pacienteId`, `origem`, `status`, `valor`, `dataCompetencia`, `descricao`, `numero`, `codigoVerificacao`, `rpsSerie`, `rpsNumero`, `pdfUrl`, `xmlUrl`, `mensagemPrefeitura` (sem números de documento), `podeCancelar`, `alerta` (`ESTORNO` ou `CHARGEBACK`), `alertaMensagem`, `emitidaPorNome`, `emitidaEm`, `canceladaPorNome`, `canceladaEm`, `atualizadaEm` e `aviso`.

### Regras da emissão
- **Origem:**
  - vinculada (`COBRANCA_ASAAS`) quando todo o valor recebido veio de uma única cobrança Asaas `CONFIRMADA` ou `RECEBIDA`. A nota leva o `payment` e o teto é o `valorBaixado` da cobrança, que já vem descontado do estorno parcial (`BaixaContaReceberAsaas.registrarDevolucao`);
  - avulsa (`AVULSA`) quando houve recebimento manual (sozinho ou junto com cobranças). A nota leva o `customer` resolvido pelo vínculo do paciente e o teto é o total recebido da conta.
- **Valor:** nunca maior que o recebido. Acima disso, 400 no campo `valor`: "O valor da nota não pode ser maior que o valor recebido (R$ 150,00)."
- **Bloqueios:**
  - conta cancelada ou sem valor recebido: 400;
  - cobrança da conta `CONTESTADA` (chargeback) ou `ESTORNADA` e nada recebido depois: 409. Se a conta foi paga de novo (outra cobrança ou recebimento manual), a emissão segue normalmente;
  - configuração fiscal ausente ou incompleta: 409.
- **Tomador, antes de chamar o Asaas (400 apontando o cadastro):**
  - CPF válido do responsável (quando tem nome e CPF) ou do paciente;
  - endereço completo do paciente: CEP com 8 dígitos, logradouro, número, bairro, cidade e estado. A mensagem cita só o nome dos campos que faltam.
- **Endereço do cliente no Asaas:**
  - cliente criado pelo Bokka (`criadoPeloBokka == true`) sem endereço sincronizado (criado antes da Fase 1 ou pelo caminho sem endereço), ou com o cadastro do paciente alterado depois: `PUT /customers/{id}` com o endereço atual antes de agendar. O vínculo guarda `enderecoSincronizadoEm`;
  - cliente que a clínica já tinha no Asaas (`criadoPeloBokka == false`): nunca é sobrescrito. A resposta traz um `aviso` para completar o endereço no painel do Asaas, e a recusa da nota acrescenta essa orientação.
- **Descrição:** a mesma trava da configuração (sem procedimento, dente, face, diagnóstico ou número de documento).
- **Idempotência:**
  - pedir de novo com uma nota ativa na conta devolve a mesma (clique duplo);
  - reserva `CRIANDO` recente: 409 "Já existe uma nota fiscal sendo emitida para esta conta...";
  - POST sem resposta (rede, 429, 5xx): a reserva fica `INCERTA` e a conta continua travada. A próxima emissão (ou o "Atualizar situação") procura no Asaas por `externalReference` antes de criar outra. Sem nada no Asaas, o "Atualizar situação" libera a reserva com 409 "A nota fiscal não chegou a ser criada no Asaas. Emita a nota novamente.";
  - recusa clara do Asaas (4xx) apaga a reserva e libera a conta.
- **Autorização:** logo depois do agendamento. Se não responder, a nota fica `AGENDADA` com o `aviso` "A nota foi enviada ao Asaas e aguarda a prefeitura. Clique em Atualizar situação em alguns minutos."
- **Cancelamento:** só `AUTORIZADA` e com `suportaCancelamento == true` na configuração. Município sem suporte: 409 orientando a cancelar no portal da prefeitura. Valor desconhecido (`null`): 409 pedindo para verificar a configuração de novo. A nota nunca é apagada; guarda quem pediu e quando.

### Webhook (implementado)
- **Transições:** nunca voltam atrás. Reentrega só completa dados (número, PDF); evento atrasado responde `IGNORADO_FORA_DE_ORDEM`.
  - Reserva interna aceita qualquer situação real; `CANCELADA` é final.
  - `AUTORIZADA` só vai para `CANCELANDO`, `CANCELADA` ou `CANCELAMENTO_RECUSADO`.
  - `ERRO` só volta a `SINCRONIZADA` ou `AUTORIZADA` (nota corrigida no painel), e só se a conta não tiver outra nota ativa.
- **Efeitos:**
  - `INVOICE_ERROR` libera o índice `ativa` (a clínica pode emitir de novo);
  - ao autorizar, o saldo do Asaas é invalidado (a emissão é tarifada);
  - toda mudança sobe a versão do financeiro (`VersaoFinanceiroService.mudou`).
- **Nota desconhecida** (emitida no painel do Asaas): `IGNORADO_NOTA_DESCONHECIDA`. A reserva cuja resposta se perdeu é adotada pela `externalReference`.
- **O registro do evento** guarda `asaasInvoiceId`.

### Alerta de pagamento desfeito
`PAYMENT_REFUNDED` (estorno total) e `PAYMENT_CHARGEBACK_REQUESTED`/`PAYMENT_CHARGEBACK_DISPUTE` em conta com nota `AUTORIZADA` (ou `CANCELAMENTO_RECUSADO`) marcam `alerta` = `ESTORNO` ou `CHARGEBACK`, só quando o pagamento desfeito afeta a nota:
- nota vinculada: o pagamento desfeito é o `asaasPaymentId` da própria nota;
- nota avulsa: o pagamento desfeito tirou valor da conta e o recebido ficou abaixo do valor da nota.

A nota nunca é cancelada sozinha. Se o pagamento foi desfeito enquanto a nota estava na prefeitura, o alerta é marcado quando ela é autorizada, com as mesmas regras (na avulsa, só para cobrança desfeita depois da emissão).

### Coleção `asaas_notas_fiscais`
- Índices:
  - `clinica_invoice_unique`: único parcial (`clinicaId`, `asaasInvoiceId`) quando o id é texto;
  - `clinica_conta_ativa_unique`: único parcial (`clinicaId`, `contaReceberId`) com `ativa: true`;
  - `clinica_conta_recentes`, `clinica_paciente_recentes` e `clinica_recentes` para as listagens.
- Auditoria: `emitidaPorUserId/Nome/Em`, `canceladaPorUserId/Nome/Em`, `origem`, `asaasPaymentId`, `ultimoEventoAsaas`, `mensagemPrefeitura` (sanitizada) e `@Version`.

---

## Respostas reais do sandbox (QA)

### Conta Asaas de pessoa física (CPF)
| Chamada | Resposta | Tratamento no Bokka |
|---|---|---|
| `GET /v3/fiscalInfo/` | 404 com corpo vazio | `dadosFiscaisConfigurados: false` (mesma leitura de conta sem dados fiscais) |
| `GET /v3/fiscalInfo/municipalOptions` | 400 com o código `invalid_person_type` (o recurso só existe para pessoa jurídica) | `contaPessoaJuridica: false`, aviso de conta de pessoa física, `aptaParaEmitir: false`. Antes era lido como município não integrado, o que confundia |
| `POST /v3/invoices` | 400 com o código `invalid_fiscal_info` | 400 com as descrições do Asaas sem documentos (regra geral de recusa). Na prática não chega aqui: a tela já mostra que a conta não está apta |

### Confirmações
- O `PUT /v3/webhooks/{id}` aceitou os 20 eventos.
- `issTax` em `GET /fiscalInfo/services` vem em percentual inteiro (por exemplo, 5).

---

## Fontes
- https://docs.asaas.com/reference/recuperar-informacoes-fiscais
- https://docs.asaas.com/reference/listar-configuracoes-municipais
- https://docs.asaas.com/reference/listar-servicos-municipais
- https://docs.asaas.com/reference/agendar-nota-fiscal
- https://docs.asaas.com/docs/webhook-para-notas-fiscais
- https://docs.asaas.com/reference/criar-novo-cliente
