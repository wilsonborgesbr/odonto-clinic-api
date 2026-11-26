# Revisão de textos — Nova leva (Segurança + Fase 3 + Página de Erro + Esboços)

Levantamento consolidado de copywriting/UX writing para decisão do Wilson antes de organizar os commits. **Nenhum arquivo do sistema ou dos esboços foi alterado.**

- **Escopo — Sistema real:** todo texto novo/alterado nesta leva no Backend (`src/main/java/com/example/demo/...` + templates de e-mail) e no Frontend (`odonto-clinic-web/src/...`).
- **Escopo — Esboços:** páginas ativas em `docs/landing-esbocos/` (`erro.html`, `cadastro.html`, `suporte.html`, `r36-cadastro.html`, `planos.html`; `index.html` foi verificado e é índice interno).
- **Referência de tom:** concorrentes brasileiros de gestão para clínicas odontológicas (**Simples Dental**, **Clinicorp**, **Dental Office / Codental**, **Feegow**) + decisões já fechadas na revisão anterior (`docs/revisao-textos-sistema.md`, `docs/revisao-textos-esbocos.md` e `docs/pesquisa-completa-copywriting-nicho-odonto.md`).

---

## Resumo executivo

| Origem | O que realmente vale trocar | Sugestões opcionais (polimento) | Pendências da revisão anterior |
|---|---:|---:|---:|
| **Backend (sistema real)** | 6 | 0 | — |
| **Frontend (sistema real)** | 9 *(incl. padronização global de "Tente novamente")* | 8 | — |
| **Esboço novo (`erro.html`)** | 2 *(espelham `PaginaErro.tsx`, se Wilson reabrir)* | 1 | — |
| **Esboços da landing** | 7 | 5 | 5 |
| **Total** | **24** | **14** | **5** |

### Padrão dos concorrentes brasileiros e os 5 desvios desta leva

Os líderes brasileiros de software odontológico adotam um tom **B2B claro, direto, humano e profissional**: sem jargão técnico, mas também sem coloquialismo de chat. Os desvios encontrados nesta leva concentram-se em 5 padrões recorrentes:

1. **`"a pessoa"` / `"dela"` / `"quem cuida"` / `"quem for"`** no lugar de `usuário`, `funcionário`, `dentista` ou `administrador`.
2. **`"Tente de novo"` / `"Tentar de novo"` / `"conectado de novo"`** convivendo com **`"Tente novamente"`** (o backend e `lib/api.ts` já usam `"Tente novamente"`, padrão B2B).
3. **Expressões faladas em fluxos críticos:** `"dar o cargo"`, `"pode se editar"`, `"é só entrar"`, `"sem muitos acentos"`, `"deixa de valer"`, `"continuam lá"`, `"Confira sua internet"`, `"o acesso volta"`, `"Não deu para copiar"`, `"fale com a gente"`, `"em cima do outro"`.
4. **Nomes diferentes para o mesmo produto no backend:** `"Google Calendar"`, `"agenda Google"` e o jargão `"escopo"` ainda aparecem em `UsuarioController.java`, enquanto o frontend já padronizou **`"Google Agenda"`** e removeu `"escopo"` na revisão anterior (§6.11 e §6.18).
5. **`"vencido"` vs `"expirado"`:** `AtivarConta.tsx` usa `"Convite inválido ou vencido"`, enquanto `RedefinirSenha.tsx`, `ConfirmarEmail.tsx` e `AuthTokenService.java` usam **`"expirado"`**.

---

## Conferência: `PaginaErro.tsx` vs `docs/landing-esbocos/erro.html`

- **Resultado:** **100% fiel, caractere por caractere**, nos dois estados (`erro` e `fora`), títulos da aba (`Algo deu errado · Bokka` / `Sem resposta · Bokka`), `h1` (`Algo deu errado por aqui` / `O Bokka não está respondendo`), textos de apoio, botões (`Recarregar página` / `Recarregando…` / `Voltar para o início` / `Voltar para o login`) e contato (`Contato: suporte@bokka.com.br` com `mailto:suporte@bokka.com.br?subject=Erro%20no%20Bokka`). **Zero divergência.**

---

## Parte A — Sistema Real (Backend + Frontend)

### A1. O que realmente vale trocar

#### Backend (`src/main/java/com/example/demo/`)

| # | Arquivo e linha | Texto atual | Sugestão | Motivo |
|---|---|---|---|---|
| **S1** | `util/LimiteSenha.java:12` | `A senha é longa demais. Use até 72 caracteres, sem muitos acentos ou símbolos especiais` | `Senha muito longa. Use até 72 caracteres (acentos e símbolos ocupam mais espaço).` | `"sem muitos acentos"` soa informal/infantil e falta ponto final. |
| **S2** | `controller/UsuarioController.java:79,105,320` | `:79` `Somente o proprietário ou sócio pode conceder a integração com o Google Calendar.`<br>`:105` `Somente o proprietário ou sócio pode definir o escopo da agenda Google de um usuário.`<br>`:320` `Somente o proprietário ou sócio pode mudar o dentista vinculado a quem usa o Google Calendar.` | `:79` `Somente o proprietário ou sócio pode conceder a integração com o Google Agenda.`<br>`:105` `Somente o proprietário ou sócio pode definir quais consultas vão para o Google Agenda de um usuário.`<br>`:320` `Somente o proprietário ou sócio pode alterar o dentista vinculado a usuários com Google Agenda.` | Jargão técnico (`escopo`) + 3 nomes diferentes (`Google Calendar`, `agenda Google`, `Google Agenda`), contrariando o padrão fechado na revisão anterior (§6.11 e §6.18). |
| **S3** | `controller/UsuarioController.java:98` | `Somente o proprietário ou sócio pode dar o cargo de sócio.` | `Somente o proprietário ou sócio pode atribuir o cargo de sócio.` | `"dar o cargo"` soa coloquial demais. |
| **S4** | `controller/UsuarioController.java:255` | `A senha é definida pela própria pessoa, pelo convite enviado por e-mail.` | `A senha deve ser definida pelo próprio usuário pelo link de convite enviado por e-mail.` | `"pela própria pessoa"` destoa do restante do backend (que usa `"usuário"`). |
| **S5** | `controller/UsuarioController.java:314` | `Somente o proprietário ou sócio pode mudar o próprio vínculo.` | `Somente o proprietário ou sócio pode alterar o próprio vínculo.` | Consistência com `"alterar um sócio"` (`:90`) e tom profissional. |
| **S6** | `service/FuncionarioService.java:67` e `service/DentistaService.java:73` | `Somente o proprietário ou sócio pode ver os inativos.` | `Somente o proprietário ou sócio pode visualizar cadastros inativos.` | `"ver os inativos"` soa seco/coloquial ao lado de `"inativar/reativar"`. |

#### Frontend (`odonto-clinic-web/src/`)

| # | Arquivo e linha | Texto atual | Sugestão | Motivo |
|---|---|---|---|---|
| **S7** | `pages/AtivarConta.tsx:134,149-150` | `Convite inválido ou vencido` / `O convite vale por 72 horas e só pode ser usado uma vez. Se você já criou sua senha, é só entrar. Se não, peça um novo convite a quem cuida dos usuários da clínica.` | `Convite inválido ou expirado` / `Este convite é válido por 72 horas e tem uso único. Se você já definiu sua senha, acesse pela tela de login. Caso contrário, solicite um novo convite ao administrador da clínica.` | `"é só entrar"` e `"quem cuida dos usuários"` soam infantis; `"vencido"` destoa de `"expirado"` (usado em `RedefinirSenha`, `ConfirmarEmail` e backend). |
| **S8** | `pages/AtivarConta.tsx:121,125` | `Tentar de novo` / `Não conseguimos verificar o convite agora. Confira sua internet e tente de novo em instantes.` | `Tentar novamente` / `Não foi possível verificar o convite agora. Confira sua conexão e tente novamente em instantes.` | `"Confira sua internet"` + `"tente de novo"` soam coloquiais (`PaginaErro` já usa `"conexão"`). |
| **S9** | `pages/AtivarConta.tsx:156,162` | `${convite.nomeConvidante} convidou você para a equipe ${convite.clinicaNome} no Bokka.` | `${convite.nomeConvidante} convidou você para a equipe de ${convite.clinicaNome} no Bokka.` *(ou `para acessar ${convite.clinicaNome} no Bokka.`)* | Falta preposição (`"para a equipe Consultório Dra. Ana"` soa truncado). |
| **S10** | `pages/funcionarios/FuncionariosPage.tsx:411` e `pages/dentistas/DentistasPage.tsx:434` | `Tem certeza que deseja inativar ${confirmar?.nome}? Se houver um usuário vinculado a este cadastro, a pessoa perde o acesso ao sistema e o Google Agenda dela é desconectado. Ao reativar, o acesso volta, mas o Google precisa ser conectado de novo.` | `Tem certeza que deseja inativar ${confirmar?.nome}? Se houver um usuário vinculado, o acesso ao sistema será bloqueado e a integração com o Google Agenda será desconectada. Ao reativar o cadastro, o acesso retorna, mas será necessário reconectar o Google Agenda.` | Acúmulo de 4 coloquialismos (`"a pessoa"`, `"dela"`, `"o acesso volta"`, `"conectado de novo"`) em confirmação crítica. |
| **S11** | `pages/Usuarios.tsx:358` | `Só o proprietário pode se editar` | `Somente o proprietário pode editar seus próprios dados` | `"pode se editar"` soa amador (o backend em `UsuarioController:241` já usa redação limpa). |
| **S12** | `pages/Usuarios.tsx:412,414` | `Informe os dados, o cargo e o que a pessoa pode ver.` / `Ajuste cargo e permissões. A senha será criada pela própria pessoa, pelo convite.` | `Informe os dados, o cargo e as permissões de acesso.` / `Ajuste cargo e permissões. A senha será definida pelo usuário no link de convite.` | `"ver"` reduz o papel (usuário também opera); `"pela própria pessoa, pelo convite"` é coloquial. |
| **S13** | `pages/Usuarios.tsx:602,702` | `Se este cadastro for inativado, a pessoa perde o acesso ao sistema.` / `Se mudar o e-mail, o convite anterior deixa de valer e um novo é enviado.` | `Ao inativar o cadastro vinculado, o acesso deste usuário ao sistema também é bloqueado.` / `Ao alterar o e-mail, o convite anterior é cancelado e um novo é enviado.` | `"deixa de valer"` e `"a pessoa"` soam informais. |
| **S14** | `pages/Usuarios.tsx:846-854` | Parágrafo longo com `"esta pessoa"`, `"ela recebe"`, `"e só o proprietário ou sócio muda"`, `"Ela conecta"`, `"continuam lá"`. | `Este usuário poderá sincronizar {escopo} (com o nome dos pacientes) na própria conta do Google Agenda. A conexão é feita em Configurações. Ao retirar a permissão, a sincronização é pausada e os eventos já criados permanecem no Google.` | Prolixo e muito falado (`"continuam lá"`). |
| **S15** | `pages/Usuarios.tsx:200,209,219`; `pages/funcionarios/FuncionariosPage.tsx:130,143,154,250`; `pages/dentistas/DentistasPage.tsx:124,137,153,264` | `Tente de novo` / `Tentar de novo` | `Tente novamente` / `Tentar novamente` | Padroniza o frontend com o backend e `lib/api.ts` (padrão SaaS B2B). |

---

### A2. Comentários / sugestões opcionais — Sistema real (polimento, não obrigatório)

| # | Arquivo e linha | Texto atual | Sugestão opcional |
|---|---|---|---|
| **O1** | `pages/funcionarios/FuncionariosPage.tsx:269` e `pages/dentistas/DentistasPage.tsx:283` | `Quem for inativado aparece aqui e pode ser reativado.` | `Funcionários/Dentistas inativados aparecem aqui e podem ser reativados quando necessário.` |
| **O2** | `pages/Usuarios.tsx:233` | `...o que cada pessoa pode ver.` | `...defina o que cada usuário pode fazer.` |
| **O3** | `pages/Usuarios.tsx:286,578,580` | `Só` / `mudar` | `Somente` / `alterar` |
| **O4** | `pages/Usuarios.tsx:610` | `Não há funcionário ou dentista ativo sem usuário para vincular.` | `Nenhum funcionário ou dentista ativo disponível para vínculo.` |
| **O5** | `pages/Usuarios.tsx:718` | `Funcionário ou dentista (opcional)` | `Vincular a funcionário ou dentista (opcional)` |
| **O6** | `pages/Usuarios.tsx:756` | `Permissões personalizadas para esta pessoa.` | `Permissões personalizadas para este usuário.` |
| **O7** | `lib/api.ts:116` | `O servidor teve um problema. Tente novamente em instantes.` | `Ocorreu uma instabilidade no servidor. Tente novamente em instantes.` |
| **O8** | `pages/PaginaErro.tsx:11,12,18` | Já aprovado no esboço `erro.html` | Ver **Parte B1** abaixo (aplicar apenas se o Wilson quiser alinhar `"tente de novo"` → `"tente novamente"` e `"mostrar"` → `"carregar"` nos dois lugares). |

---

### A3. O que já está ótimo no sistema real (não precisa mexer)

- `GlobalExceptionHandler.java` (`"Erro interno. Tente novamente."`, `"Dados inválidos. Confira os campos e tente novamente."`, `"Já existe um cadastro com esses dados."`).
- `AuthController.java`, `ConviteUsuarioService.java`, `VinculoUsuarioService.java`, `LoginService.java` (mensagem de conta pendente), `FuncionarioService.java` / `DentistaService.java` (mensagens de inativar/reativar), `SecurityConfig.java`.
- Templates de e-mail `convite-ativacao.html` e `convite-ativacao.txt`.
- Títulos e CTAs principais de `AtivarConta.tsx` (`"Boas-vindas, {nome}!"`, `"Crie sua senha"`, `"Ativar conta e entrar"`) e `Usuarios.tsx` (`"Criar e enviar convite"`, `"Reenviar convite"`, `"Pendente de ativação"`).

---

## Parte B — Esboços em `docs/landing-esbocos/`

### B1. Esboço novo desta leva: `docs/landing-esbocos/erro.html`

> **Nota:** `erro.html` já foi aprovado pelo Wilson e está espelhado 100% em `odonto-clinic-web/src/pages/PaginaErro.tsx`. Os 2 ajustes abaixo são recomendados **apenas se o Wilson quiser unificar o tom** com o restante da leva (e, se aprovados, devem ser aplicados tanto em `erro.html` quanto em `PaginaErro.tsx`).

| # | Arquivo e linha | Texto atual | Sugestão | Motivo |
|---|---|---|---|---|
| **E1** | `docs/landing-esbocos/erro.html:71` *(espelho: `PaginaErro.tsx:12`)* | `O sistema encontrou um problema e não conseguiu mostrar esta página. Recarregue para tentar de novo.` | `O sistema encontrou um problema e não conseguiu carregar esta página. Recarregue para tentar novamente.` | `"tentar de novo"` → `"tentar novamente"` (padrão da leva); `"carregar"` soa mais natural e profissional que `"mostrar"` (Simples Dental usa `"carregamento/recarregar"`). |
| **E2** | `docs/landing-esbocos/erro.html:103` *(espelho: `PaginaErro.tsx:18`)* | `Pode ser uma instabilidade do sistema ou da sua internet. Confira a conexão e tente de novo em alguns minutos.` | `Pode ser uma instabilidade do sistema ou da sua conexão. Verifique e tente novamente em alguns minutos.` | `"tente de novo"` → `"tente novamente"` + elimina a repetição `"sua internet"` / `"a conexão"` em sequência. |

- **Comentário opcional (`erro.html:70` / `PaginaErro.tsx:11`):** `"Algo deu errado por aqui"` → opcional: `"Algo deu errado"` ou `"Não foi possível carregar esta página"` (`"por aqui"` tem leve tom de chat, mas é aceitável se o Wilson preferir manter o tom acolhedor).
- **Já ótimo em `erro.html`:** `"O Bokka não está respondendo"`, `"Recarregar página"` / `"Recarregando…"`, `"Voltar para o login"` / `"Voltar para o início"`, `"Contato: suporte@bokka.com.br"`.

---

### B2. Achados novos nos demais esboços ativos (fora da revisão anterior ou aplicados parcialmente)

| # | Arquivo e linha | Texto atual | Sugestão | Motivo |
|---|---|---|---|---|
| **E3** | `docs/landing-esbocos/suporte.html:903` | `O atendimento pelo WhatsApp está chegando. Por enquanto, fale com a gente pelo e-mail.` | `O atendimento pelo WhatsApp estará disponível em breve. Por enquanto, fale com a nossa equipe por e-mail.` | `"fale com a gente"` destoa da própria página (`:887` já usa `"Fale com a nossa equipe"`) e soa informal demais para suporte B2B. |
| **E4** | `docs/landing-esbocos/suporte.html:1027` *(feedback JS ao copiar e-mail)* | `Não deu para copiar. O e-mail é ` + email | `Não foi possível copiar. O e-mail é ` + email | `"Não deu para copiar"` é linguagem falada. |
| **E5** | `docs/landing-esbocos/cadastro.html:392` *(resumo de erros do formulário)* | `Falta corrigir 1 campo.` / `Falta corrigir ${ruins.length} campos.` | `Corrija 1 campo destacado abaixo.` / `Corrija os ${ruins.length} campos destacados abaixo.` | `"Falta corrigir 3 campos"` tem desvio coloquial de concordância e não orienta onde olhar. |
| **E6** | `docs/landing-esbocos/cadastro.html:311` *(erro de código em uso)* | `Esse código já existe, escolha outro.` | `Este código já está em uso. Escolha outro.` | Mais claro e natural que `"já existe"`, com pontuação correta (ponto em vez de vírgula). |
| **E7** | `docs/landing-esbocos/r36-cadastro.html:1617` *(FAQ "Preciso instalar alguma coisa?")* | `Não. O Bokka funciona no navegador. É só entrar com o seu e-mail, a senha e o código da clínica.` | `Não. O Bokka funciona direto no navegador. Basta acessar com seu e-mail, senha e código da clínica.` | `"É só entrar"` soa coloquial/infantil (mesmo padrão de `AtivarConta.tsx:149`). *Fato conferido em `Login.tsx:48`: o login real ainda exige o código da clínica, então a menção aos 3 campos segue correta.* |
| **E8** | `docs/landing-esbocos/r36-cadastro.html:888` *(aba Agenda)* | `A recepção marca, confirma e encaixa sem colocar um paciente em cima do outro.` | `A recepção marca, confirma e faz encaixes sem sobrepor horários.` *(ou `...sem conflito de horários.`)* | `"em cima do outro"` é bem coloquial e ainda se repete no depoimento 2 (`:1514`). No depoimento (fala espontânea de cliente) funciona; na descrição oficial do módulo destoa dos concorrentes. |
| **E9** | `docs/landing-esbocos/r36-cadastro.html:838,886,1482,1504` *(inconsistência restante de B7)* | `"ficha"` ainda aparece no hero (`:838`), subtítulo de funcionalidades (`:886`), aba Financeiro (`:1482`) e passo 3 (`:1504`), enquanto a aba (`:887`, `:896`) e os planos/tabela já foram padronizados para `"prontuário"`. | Padronizar para `"prontuário"` nesses 4 pontos (ex.: `"Agenda, prontuário com odontograma..."`, `"...no mesmo lugar que a agenda e o prontuário"`). | Conclui a padronização já aprovada em B7; dentistas buscam `"prontuário"`. |

---

### B3. Comentários / sugestões opcionais — Esboços (polimento, não obrigatório)

| # | Arquivo e linha | Texto atual | Sugestão opcional |
|---|---|---|---|
| **EO1** | `docs/landing-esbocos/cadastro.html:313` | `Repita a senha.` / `As senhas não são iguais.` | `Confirme a senha.` *(bate com o label)* / `As senhas não conferem.` |
| **EO2** | `docs/landing-esbocos/suporte.html:894` | `mande um print da tela` | `envie um print da tela` *(ou `envie uma captura de tela`)* |
| **EO3** | `docs/landing-esbocos/r36-cadastro.html:1495,1503` | `3 pessoas` / `cada pessoa pode ver e fazer` | `3 usuários` / `cada usuário pode ver e fazer` *(alinha com a Rodada 25)* |
| **EO4** | `docs/landing-esbocos/r36-cadastro.html:1587` e `planos.html:969` | `pedir a exportação de tudo` | `solicitar a exportação dos seus dados` *(mais seguro/LGPD)* |
| **EO5** | `docs/landing-esbocos/planos.html:1028` | `a proposta é montada sob consulta` | `a proposta é personalizada sob consulta` |

---

### B4. Lembrete: itens da revisão anterior (`docs/revisao-textos-esbocos.md`) ainda não aplicados nos arquivos

Já foram aplicados nos arquivos atuais: `A1`, `A2`, `A3`, `B1–B6`, `B7` *(parcial)*, `B9`, `B11–B14`, `C1–C11`. Continuam abertos hoje:

| ID anterior | Arquivo e linha | Texto atual | Ponto pendente |
|---|---|---|---|
| **A4** | `r36-cadastro.html:1551`, `planos.html:933,1019` | `Suporte prioritário no WhatsApp` | Sem selo `"Em breve"`, contradizendo `suporte.html:902`. |
| **A5** | `r36-cadastro.html:1562`, `planos.html:944,1010` | `Relatórios de produtividade e rentabilidade` | Rentabilidade não existe no app hoje. |
| **B8** | `r36-cadastro.html:1482` | `Parcelas e vencimentos de quem recebe e de quem paga` | Sugestão anterior: `Parcelas e vencimentos do que você tem a receber e a pagar`. |
| **B10** | `r36-cadastro.html:1568-1573`, `planos.html:950-955` | `Solução corporativa sob medida` + `Condições sob medida...` | `"sob medida"` aparece 3× no mesmo card; `"Solução corporativa"` soa distante do nicho. |
| **FAQ pós-teste** | `r36-cadastro.html:1617`, `planos.html:1033` | `o acesso fica bloqueado até a assinatura, e seus dados não são apagados na hora.` | `"não são apagados na hora"` soa informal e assusta; sugestão anterior: `o acesso fica pausado até você assinar, e seus dados permanecem salvos`. |
