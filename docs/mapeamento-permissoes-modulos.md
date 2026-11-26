# Permissão por módulo no backend: mapeamento

Data: 30/11/2026. Autor: Backend. Situação: **aplicada no código** (agenda e os dez módulos), sem commit e sem deploy.

## 1. Regra por endpoint

Onde há mais de uma permissão, basta ter uma delas.

| Módulo | Endpoint | Permissão |
| :-- | :-- | :-- |
| Pacientes | `GET /api/pacientes`, `GET /api/pacientes/resumo` | `PACIENTES`, `AGENDAMENTOS` ou `AUDITORIA_FINANCEIRA` |
| Pacientes | `GET /api/pacientes/{id}` (ficha completa) | `PACIENTES`, `AGENDAMENTOS` ou `ODONTOGRAMA` |
| Pacientes | criar, editar, inativar, reativar | `PACIENTES` |
| Anamnese | todos | `ANAMNESE` |
| Documentos | todos | `DOCUMENTOS` |
| Financeiro | `/api/contas-receber/**` e `/api/contas-pagar/**` | `AUDITORIA_FINANCEIRA` |
| Financeiro | exceção: `POST /api/contas-pagar` | `AUDITORIA_FINANCEIRA` ou `ESTOQUE` |
| Estoque | leituras | `ESTOQUE` ou `AUDITORIA_FINANCEIRA` |
| Estoque | criar, editar, excluir | `ESTOQUE` |

Motivo das exceções:
- **Pacientes:** a agenda e o contas a receber escolhem o paciente por nome; a agenda lê a ficha para saber se é convênio; a tela do odontograma exige só `ODONTOGRAMA` e lê a ficha.
- **`POST /api/contas-pagar`:** cadastrar item no estoque lança a despesa (`EstoquePage.tsx`). ESTOQUISTA e AUXILIAR_CLINICO não têm `AUDITORIA_FINANCEIRA`.
- **Leitura do estoque:** a tela do financeiro mostra o investimento em estoque (`AuditoriaPage.tsx`). FINANCEIRO não tem `ESTOQUE`.

## 2. Quem perde acesso pela API (cargos padrão)

| Cargo | Perde |
| :-- | :-- |
| PROPRIETARIO, SOCIO, ADMINISTRADOR | nada |
| DENTISTA | financeiro e estoque |
| RECEPCIONISTA | anamnese, financeiro e estoque |
| AUXILIAR_CLINICO | documentos e financeiro (mantém o lançamento da compra de estoque) |
| FINANCEIRO | ficha completa e escrita de paciente, anamnese, documentos, escrita de estoque |
| ESTOQUISTA | pacientes, anamnese, documentos, financeiro (mantém o lançamento da compra) |

O que muda na tela para cargos padrão: RECEPCIONISTA hoje vê as anamneses na ficha do paciente, e AUXILIAR_CLINICO vê os documentos. As duas seções deixam de aparecer.

## 3. Ajustes de frontend antes de travar

| # | Onde | Ajuste | Quem é afetado |
| :-- | :-- | :-- | :-- |
| 1 | `PacienteDetalhePage.tsx:498`, `PacienteDetalheModal.tsx:370` | mostrar `PacienteAnamneses` só com `ANAMNESE` | RECEPCIONISTA |
| 2 | `PacienteDetalhePage.tsx:546`, `PacienteDetalheModal.tsx:424` | mostrar `PacienteDocumentos` só com `DOCUMENTOS` | AUXILIAR_CLINICO |
| 3 | `GlobalSearch.tsx:58` | `usePacientes` só com `PACIENTES` (o resultado abre `/pacientes/:id`, que exige isso) | ESTOQUISTA, FINANCEIRO |
| 4 | `PacienteCombobox.tsx:64` | trocar `usePaciente` por `usePacienteNomes` (`/resumo`) para achar o nome do paciente já escolhido; o CPF deixa de vir nesse caso | FINANCEIRO, ao editar conta a receber |
| 5 | `PacienteDetalheModal.tsx:64` | esconder a edição sem `PACIENTES` (o modal também abre pela agenda) | só permissão personalizada |
| 6 | `GlobalSearch.tsx:62-63` | condicionar `useDentistas` e `useFuncionarios` (recomendação do Frontend) | preparo para a próxima frente |

Sem mudança: `Dashboard`, `NotificationsPanel`, `EstoquePage`, `AuditoriaPage`, `AgendaPage`, `AgendamentoForm`, `PacientesPage`, `OdontogramaPacientePage`.

## 4. Segunda rodada: procedimentos, odontogramas, dentistas, funcionários e convênios

| Módulo | Endpoint | Permissão |
| :-- | :-- | :-- |
| Procedimentos | leituras | `PROCEDIMENTOS` ou `ODONTOGRAMA` |
| Procedimentos | criar, editar, excluir | `PROCEDIMENTOS` |
| Procedimentos | `POST /{id}/vincular-odontograma` | `PROCEDIMENTOS` **e** `ODONTOGRAMA` |
| Odontogramas | leituras | `ODONTOGRAMA` ou `PROCEDIMENTOS` |
| Odontogramas | criar | `ODONTOGRAMA` |
| Dentistas | `GET /api/dentistas` (lista) | `DENTISTAS` ou `AGENDAMENTOS` |
| Dentistas | ficha, criar, editar | `DENTISTAS` |
| Dentistas | inativar, reativar | `DENTISTAS` **e** cargo PROPRIETARIO ou SOCIO |
| Funcionários | todos, menos inativar e reativar | `FUNCIONARIOS` |
| Funcionários | inativar, reativar | `FUNCIONARIOS` **e** cargo PROPRIETARIO ou SOCIO |
| Convênios | `GET /api/convenios` (lista) | `CONVENIOS` ou `PACIENTES` |
| Convênios | `GET /api/convenios/{id}` | `CONVENIOS`, `PACIENTES` ou `AGENDAMENTOS` |
| Convênios | criar, editar, inativar, reativar | `CONVENIOS` |

Motivo das exceções:
- **Leitura cruzada de procedimentos e odontogramas:** `OdontogramaPacientePage` (rota exige só `ODONTOGRAMA`) lista os procedimentos; `PacienteProcedimentos` lê o odontograma para marcar o dente.
- **`vincular-odontograma`:** grava nos dois, então exige as duas. Todo cargo padrão com uma tem a outra.
- **Lista de dentistas:** `AgendaPage` e `AgendamentoForm`; RECEPCIONISTA e AUXILIAR_CLINICO não têm `DENTISTAS`. A lista ainda devolve CPF, e-mail, telefone e endereço; para a agenda bastariam id, nome e CRO (não alterado).
- **Convênios:** `PacienteForm` usa a lista e DENTISTA e AUXILIAR_CLINICO não têm `CONVENIOS`; a ficha do paciente mostra o convênio e também abre pela agenda.
- **Agendamento que gera procedimento:** criado dentro do servidor, então RECEPCIONISTA continua agendando procedimento.

Quem perde acesso (cargos padrão): RECEPCIONISTA perde procedimentos, odontogramas, escrita de dentistas e funcionários; DENTISTA perde funcionários e escrita de convênios; AUXILIAR_CLINICO perde escrita de dentistas, funcionários e escrita de convênios; FINANCEIRO e ESTOQUISTA perdem os cinco módulos.

Ajustes de frontend antes do deploy:

| # | Onde | Ajuste | Quem é afetado |
| :-- | :-- | :-- | :-- |
| 7 | `PacienteDetalhePage`, `PacienteDetalheModal` | mostrar `PacienteProcedimentos` só com `PROCEDIMENTOS` (sem isso aparece "Nenhum procedimento", o que é falso) | RECEPCIONISTA |
| 8 | `PacienteDetalhePage`, `PacienteDetalheModal` | consultar `useOdontogramasPorPaciente` e mostrar o cartão do odontograma só com `ODONTOGRAMA` (sem isso aparece "Nenhum registro", o que é falso) | RECEPCIONISTA |
| 9 | `PacienteProcedimentos` | esconder "marcar no odontograma" sem `ODONTOGRAMA`; em `OdontogramaPacientePage`, esconder o lançamento sem `PROCEDIMENTOS` | só permissão personalizada |

Rotas que continuam só com login, porque conferem a permissão por dentro ou são do próprio usuário: `/api/usuarios`, `/api/dashboard`, `/api/cadastros`, `/api/google-calendar`. `PermissaoPorModuloIntegracaoTest` falha se surgir outra rota em `/api` sem regra.

## 5. Conta e clínica conferidas a cada requisição

`SecurityFilter`: a conta do token precisa existir, ter o mesmo id do token, estar ativa e não bloqueada, e a clínica precisa existir e estar ativa (mesma regra do login). Cargo e permissões são lidos do banco a cada chamada. Recusa: 403 sem `mensagem`, que o frontend trata como sessão encerrada. O id é conferido porque o token localiza a conta pelo e-mail: sem isso, o token de um usuário removido valeria para quem recebesse o mesmo e-mail.

## 6. Ids de vínculo entre registros

Teste real (`VinculoEntreClinicasIntegracaoTest`): usuário da clínica A envia id da clínica B, id inexistente, id da própria clínica e vínculo não alterado.

| Campo | Criação, antes | Edição, antes | Agora |
| :-- | :-- | :-- | :-- |
| `Agendamento.pacienteId` | recusava | **aceitava** | recusa |
| `Agendamento.dentistaId` | recusava | **aceitava** | recusa |
| `Agendamento.procedimentoId` | **aceitava** | **aceitava** | recusa |
| `Anamnese.dentistaId` | **aceitava** | edição não altera | recusa |
| `Odontograma.dentistaId` | **aceitava** | não há edição | recusa |
| `ContaReceber.procedimentoId` (e parcelada) | **aceitava** | **aceitava** | recusa |
| `Paciente.convenioId` | **aceitava** | **aceitava** | recusa |
| `Anamnese.pacienteId`, `Odontograma.pacienteId`, `Documento.pacienteId` | recusava | não altera | recusa |
| `Procedimento.pacienteId`, `Procedimento.odontogramaId`, `ContaReceber.pacienteId` | recusava | recusava | recusa |
| `vincular-odontograma` (procedimento e odontograma) | recusava | não se aplica | recusa |

Gravidade: não expunha nem alterava dado da clínica B nos casos testados (a resposta só devolvia o próprio id enviado), mas gravava referência cruzada e permitia id inexistente.

Regra: o vínculo só é conferido quando muda, para não impedir a edição de registro antigo cujo dentista foi inativado ou procedimento excluído. Consequência: vínculo cruzado já gravado, se existir, não é corrigido.

## 7. Cadastro inativo tira o acesso

`AcessoUsuarioService.podeEntrar`, usado no `SecurityFilter`, no login (com código, sem código e seleção de clínica) e na recuperação de senha: se o funcionário **ou** o dentista vinculado ao usuário (`User.funcionarioId`, `User.dentistaId`) estiver com `ativo: false` na mesma clínica, o usuário não entra. Também vale ao conferir o link de redefinição (`/auth/validar-token`, com clínica ativa) e no retorno do Google (`/api/google-calendar/callback`, com clínica ativa), que são rotas abertas. Reativar o cadastro devolve o acesso, salvo se a conta também estiver desativada. Cadastro sem o campo `ativo`, inexistente ou de outra clínica não barra. PROPRIETARIO não é barrado, como já não pode ser inativado na tela de usuários.

**Quem inativa e reativa:** só PROPRIETARIO ou SOCIO (403 "Somente o proprietário ou sócio pode inativar um funcionário.", e o mesmo com "reativar" e "dentista"). ADMINISTRADOR e DENTISTA perdem essas ações.

**Listar inativos:** `GET /api/funcionarios?situacao=INATIVOS` e `GET /api/dentistas?situacao=INATIVOS`, só PROPRIETARIO ou SOCIO (403 "Somente o proprietário ou sócio pode visualizar cadastros inativos."). Mesma paginação, ordem e formato da lista padrão. Sem o parâmetro (ou `ATIVOS`) nada muda. Cadastro sem o campo `ativo` aparece entre os inativos, porque não aparece entre os ativos, e reativar o corrige. Valor inválido dá 400. A ficha (`GET /{id}`) de um inativo continua dando 404.

**Mesma pessoa em outra clínica:** CPF, CRO e e-mail são únicos só dentro da clínica; quem saiu de uma clínica abre a própria com os mesmos dados (`MesmaPessoaEmOutraClinicaIntegracaoTest`). Só o código da clínica é único no sistema. Um índice único antigo só por CPF, se sobrou no banco, impediria o cadastro como dentista na clínica nova.

**Google Calendar:** inativar o cadastro desconecta, antes de responder, todos os usuários vinculados a ele: apaga do Google os eventos que o Bokka criou (inclusive os passados), remove a conexão e revoga o acesso, como já era ao inativar o usuário. Exceção: o PROPRIETARIO com escopo `TODOS_DA_CLINICA` continua conectado. Evento que o Google recusar apagar fica na conta da pessoa e só aparece no log.

**Volta:** reativar o cadastro devolve o login, não a conexão. A pessoa reconecta em Configurações e começa do zero: nada antigo volta; "Sincronizar agora" envia os agendamentos a partir de ontem, como eventos novos. Com cadastro novo, o e-mail continua sendo do usuário antigo (criar outro dá 400) e o CPF ou CRO do cadastro inativo também: ou se reativa o cadastro, ou se vincula o usuário existente ao cadastro novo.

**Alcance:** só usuários com vínculo. `POST /api/usuarios` grava o vínculo na criação e `PUT` aceita vincular, trocar e remover (seção 9). Usuários já existentes não têm vínculo até alguém vinculá-los.

## 8. PROPRIETARIO e SOCIO: acesso total

`User.permissoesEfetivas` devolve todas as permissões para os dois cargos, com qualquer lista personalizada (ausente, vazia, parcial ou completa). Vale para as regras por URL, `USUARIOS_E_PERMISSOES`, Google Calendar, painel, pendências e o token. Nos demais cargos a lista continua valendo. `POST /api/usuarios` confere a concessão do Google pela permissão efetiva do novo usuário: lista parcial em um SOCIO não contorna a regra de que só o dono ou sócio concede.

Só PROPRIETARIO ou SOCIO dá o cargo de SOCIO, na criação e na edição (inclusive de si mesmo): os demais recebem 403 "Somente o proprietário ou sócio pode dar o cargo de sócio.". Também só eles editam, rebaixam, inativam ou reativam quem é SOCIO (403 "Somente o proprietário ou sócio pode alterar um sócio."): trocar o e-mail ou a senha de um sócio daria o acesso total dele.

## 9. Convite e ativação (Fase 3 do `plano-login-email.md`)

- `POST /api/usuarios`: sem senha (se vier, é ignorada). A conta nasce `PENDENTE_ATIVACAO`, sem `password`, e o convite sai por e-mail com link de 72 horas, de uso único, guardado só como hash SHA-256. Limite de 30 convites por clínica por hora (429).
- `POST /auth/validar-token` com `ATIVACAO_CONTA`: não consome; devolve também `nomeConvidante` quando existe.
- `POST /auth/ativar-conta` `{token, novaSenha}`: grava a senha, `statusConta = ATIVO`, `emailConfirmado = true`, consome o token e devolve o JWT. Conta desativada, bloqueada, com cadastro inativo ou de clínica inativa não ativa.
- `POST /api/usuarios/{id}/reenviar-convite`: só pendente e ativo; o link anterior deixa de valer; 3 por usuário a cada 15 minutos (429).
- `PUT /api/usuarios/{id}`: recusa `novaSenha` em conta pendente; trocar o e-mail de uma conta pendente mata o link antigo e convida o novo endereço.
- `POST /auth/login` em conta pendente: com código da clínica, 401 orientando a usar o convite; sem código, "Credenciais inválidas.". Conta pendente não usa recuperação de senha.
- Vínculo: `funcionarioId` e `dentistaId` opcionais, de cadastro ativo da clínica e sem outro usuário (inclusive inativo). No `PUT`, ausente mantém e vazio remove. Quem não é dono ou sócio não muda o próprio vínculo, nem o dentista de quem tem a permissão do Google. Trocar o dentista de quem está conectado refaz a agenda Google antes de responder.
- `GET /api/usuarios/vinculos`: `USUARIOS_E_PERMISSOES`; só `id`, `nome` e `tipo`.
- Cadastros simultâneos com o mesmo e-mail: quem perde para o índice único recebe 400 "E-mail já cadastrado nesta clínica." (`POST` e `PUT /api/usuarios`, `PUT /auth/profile`) ou "Código de clínica já em uso." (`POST /auth/register-clinica`). Qualquer outra chave duplicada responde "Já existe um cadastro com esses dados.", sem dados do banco. Depende de o índice `email_clinica_unique` existir.
- Contas existentes: `statusConta` ausente ou `ATIVO` não muda em nada; não há script para rodar.
- Deploy: front e backend juntos. O front novo não cria usuário no backend antigo, que exige senha.

## 10. Respostas de erro

| Situação | Status | `mensagem` |
| :-- | :-- | :-- |
| Regra de negócio (`ResponseStatusException`) | o da regra | a da regra, sem mudança |
| Validação de campos (`@Valid`, `CampoInvalidoException`) | 400 | objeto `{campo: mensagem}`, sem mudança |
| JSON quebrado, tipo ou valor de enum inválido no corpo, parâmetro de tipo errado, ordenação por campo inexistente | 400 | "Dados inválidos. Confira os campos e tente novamente." |
| Chave duplicada não tratada | 400 | "Já existe um cadastro com esses dados." |
| Qualquer outro erro | 500 | "Erro interno. Tente novamente." |

O detalhe do erro interno (exceção completa, método e caminho) vai só para o log do servidor; nos 400 genéricos o log guarda o tipo do erro. Senha com mais de 72 bytes (limite do BCrypt; acento conta 2) é recusada como erro do campo (`adminPassword` ou `novaSenha`) no registro, na edição de usuário, na redefinição e na ativação, antes de gravar ou de consumir o link. Rota inexistente (404), método errado (405) e tipo de conteúdo errado (415) seguem a resposta padrão do Spring. O frontend não compara o texto de nenhuma mensagem: só a exibe.

## 11. Ordem

1. Frontend (itens 1 a 9) em produção.
2. Backend logo em seguida.
3. Antes do passo 2, em produção: contar usuários com permissões personalizadas, por cargo; contar clínicas com `ativo` ausente; procurar vínculos cruzados.
