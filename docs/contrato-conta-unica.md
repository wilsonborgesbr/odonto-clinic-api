# Contrato: conta única (Modelo B)

Um e-mail e uma senha para todas as clínicas da pessoa. O login pede só e-mail e senha: com 1 clínica entra direto, com 2 ou mais devolve a escolha da clínica. Com o login feito, é possível trocar de clínica sem sair. O código da clínica deixa de existir no login. Plano de referência: estimativa do Arquiteto de 22/12/2026.

## 1. Modelo de dados

**Conta** (coleção `contas`, nova): `id`, `email` (normalizado, único entre todas as contas), `password` (hash BCrypt), `versaoSessao`, `emailConfirmado`, `emailConfirmadoEm`, `senhaBloqueada`, `semVinculoAtivoDesde`, `fotoAtualizadaEm`, `createdAt`, `updatedAt`. A senha, a versão de sessão e a foto nunca saem na API.

**Vínculo** (coleção `users`, sem mudança de papel): cada `User` continua sendo a pessoa dentro de uma clínica (papel, permissões, cadastro vinculado, ativo, convite). Novo campo `contaId`. O `User._id` continua sendo o `userId` do JWT, e nenhuma referência existente muda (Google Agenda, comissões, NFS-e, cobranças).

- Com `contaId`: e-mail, senha, versão de sessão, confirmação de e-mail e foto valem os da Conta. `User.email`, `User.emailConfirmado` e `User.fotoAtualizadaEm` são cópias mantidas iguais às da Conta (gravadas junto) para as telas e os e-mails atuais.
- Sem `contaId`: modelo anterior, com os campos do próprio `User`. Vale antes da migração e para o vínculo ainda não confirmado (seção 6).
- Campos legados (`User.password`, `User.versaoSessao`, `User.emailConfirmado`) não são apagados (plano de volta). A coleção `usuario_fotos` deixou de ser preservada: as cópias sem uso são eliminadas (seção 4 e `scripts/limpeza-fotos-usuarios.js`).

**Índices** (criados na subida, idempotentes): `contas_email_unique` (`email`, único) e `users_conta_clinica_unique` (`contaId` + `clinicaId`, único, só quando há `contaId`): uma conta tem no máximo um vínculo por clínica.

## 2. JWT e sessão

- O token de acesso ganha a claim `contaId` (nula no modelo anterior). As demais (`userId`, `clinicaId`, `clinicaNome`, `role`, `permissoes`, `versaoSessao`) seguem iguais. A claim `clinicaCodigo` deixou de ser emitida (23/12, código só no backend); tokens antigos que a trazem seguem aceitos, e o backend nunca a leu.
- `versaoSessao` é a da Conta quando há `contaId`. Trocar ou redefinir a senha sobe a versão da Conta e derruba as sessões de **todas** as clínicas.
- A cada requisição o vínculo é buscado pelo `userId` e pela `clinicaId` do token (nunca pelo e-mail, que pode mudar). Exige: vínculo existente e ativo, clínica ativa, `contaId` do token igual ao do vínculo e versão igual à da Conta. Se a conta ou a versão não conferem, a resposta é 401 "Sessão encerrada. Entre novamente.". Vincular uma conta (migração ou confirmação) exige novo login.

## 3. Login e escolha da clínica

`POST /auth/login` `{ email, password }`. O `clinicaCodigo` ainda é aceito, mas é ignorado.

- E-mail com Conta: a senha é conferida na Conta. Senha errada, conta inexistente ou `senhaBloqueada` dão a mesma resposta: 401 "Credenciais inválidas.", com o mesmo custo de BCrypt.
- Senha certa e 1 vínculo ativo: 200 `{ token, emailConfirmado }`.
- Senha certa e 2 ou mais vínculos ativos: 200 `{ status: "SELECAO_CLINICA", ticket, clinicas: [{ id, nome, logotipoAtualizadoEm }] }`, ordenadas por nome. O ticket vale 5 minutos e cai se a senha mudar.
- Senha certa e nenhum vínculo ativo: 403 "Você não tem acesso ativo a nenhuma clínica.". A pessoa pode criar a própria clínica com a mesma conta (seção 6).
- Convite pendente não muda a resposta: sem a senha certa, 401 "Credenciais inválidas."; com a senha certa e sem vínculo ativo, 403 acima. O convite chega pelo link do e-mail.
- E-mail sem Conta (antes da migração): fluxo atual sem código.

`POST /auth/login/selecionar-clinica` `{ ticket, clinicaId }`: sem mudança de formato.

`GET /auth/minhas-clinicas` (logado): `[{ id, nome, logotipoAtualizadoEm, atual }]`, só vínculos ativos em clínicas ativas. No modelo anterior, só a clínica atual.

`POST /auth/trocar-clinica` `{ clinicaId }` (logado): 200 `{ token, emailConfirmado }` com o token da outra clínica, sem pedir senha. Se a clínica não for da mesma conta, o vínculo estiver inativo, a clínica estiver inativa ou não houver Conta: 404 "Clínica não encontrada.". O frontend limpa o cache e o estado da clínica anterior.

`GET /auth/clinicas/{clinicaId}/logotipo`: imagem para a tela de escolha. Aceita o token de acesso (conta com vínculo ativo na clínica) ou o cabeçalho `X-Ticket-Selecao` com o ticket do login. Sem logotipo ou sem direito: 404 "Logotipo não cadastrado.". Cache igual ao das fotos: `?v=<logotipoAtualizadoEm>`. Fica fora do filtro de assinatura e tem limite de 120 pedidos por minuto por IP (429).

## 4. Desativar ou remover um usuário da clínica

Afeta só o **vínculo** daquela clínica. A Conta continua existindo, com a mesma senha, e os dados criados pela pessoa ficam na clínica. Sem nenhum vínculo ativo, o login responde 403 "Você não tem acesso ativo a nenhuma clínica.". Reativar o vínculo devolve o acesso com a mesma senha.

`Conta.semVinculoAtivoDesde` guarda desde quando a conta não tem nenhum vínculo que dê acesso (vínculo ativo, cadastro de funcionário ou dentista ativo e clínica ativa). É recalculado ao inativar ou reativar um usuário ou o cadastro vinculado, ao editar um usuário (a troca do cadastro vinculado pode devolver o acesso) e ao criar um vínculo. Fica nulo enquanto houver acesso e guarda a primeira data enquanto continuar sem vínculo.

**Contas inativas (decisão do Wilson, `ContaInativaService`, todo dia às 4h15 de Brasília):**

- 12 meses sem vínculo ativo: e-mail "Aviso de exclusão da sua conta no Bokka" com o botão "Manter minha conta" (`/manter-conta?token=...`, válido por 30 dias) e a data-limite. `Conta.avisoInatividadeEnviadoEm` só é gravado se o provedor aceitou o e-mail; sem chave do Resend ou com falha, não há aviso nem exclusão, e a rotina tenta de novo no dia seguinte.
- **Foto, com prazo próprio:** 30 dias sem nenhum vínculo ativo apagam a foto em `conta_fotos` e em `usuario_fotos` e limpam `fotoAtualizadaEm` na conta e nos vínculos. A Conta, o e-mail e a senha permanecem. Não depende de e-mail. A rotina confere o vínculo antes de apagar: quem tem acesso ativo em alguma clínica nunca perde a foto.
- **Ao inativar um usuário,** a clínica deixa de ver a foto na hora (404 e `fotoAtualizadaEm` nulo), inclusive a enviada depois, e a cópia daquele vínculo em `usuario_fotos` é apagada. A foto da conta não é tocada: reativado em até 30 dias, o usuário volta com ela. No vínculo sem conta, a cópia apagada é a única foto.
- 30 dias depois do aviso, ainda sem vínculo ativo: a Conta é apagada (e-mail, senha e, se ainda houver, foto) e a cópia da senha nos vínculos. As fotos são apagadas antes de o `contaId` sair dos vínculos. Os vínculos e os registros ficam com as clínicas, sem conta, sem senha e sem o e-mail: para a pessoa voltar, a clínica precisa convidá-la novamente.
- Antes de avisar e antes de excluir, a rotina recalcula o vínculo. Ganhar um vínculo ativo (reativação, convite aceito, clínica cadastrada) limpa a data e o aviso, **salvo a marca de exclusão pedida pelo titular** (abaixo), que só o cadastro de uma nova clínica retira.
- `POST /auth/manter-conta` `{ token }` (público): 200 `{ mensagem: "Sua conta foi mantida. Ela continua disponível para acessar uma clínica ou cadastrar a sua." }`; o prazo de 12 meses recomeça. Link inválido, vencido ou já usado: 400 com a mensagem padrão de link. **Frontend:** página `/manter-conta` que lê o `token` da URL, chama o endpoint e mostra a mensagem.
- Na exclusão, o e-mail também sai dos vínculos: vira `excluido-<id do vínculo>@conta-excluida.invalid` (único por causa do índice de e-mail por clínica; o domínio `.invalid` não recebe mensagens).
- Exclusão a pedido: `POST /auth/excluir-conta` `{ senhaAtual }` (logado). Senha ausente ou errada: 400 em `senhaAtual`. Proprietário de clínica ativa: 409 "Você é o proprietário de uma clínica ativa. Para excluir a sua conta, fale antes com o suporte pelo e-mail suporte@bokka.com.br.". Senão, 200 "Sua conta foi excluída.": os vínculos ficam inativos nas clínicas e a conta é apagada como na rotina. Antes de apagar, a exclusão invalida o link de manter a conta e grava `semVinculoAtivoDesde` e `avisoInatividadeEnviadoEm` = 01/01/1970, marca do pedido do titular. Uma exclusão interrompida é concluída pela rotina no dia seguinte, mesmo que algum vínculo ainda esteja ativo (salvo se a conta for proprietária de clínica ativa), com o mesmo registro "Conta <id> excluída a pedido do titular." no log. Enquanto pendente, o pedido continua valendo: reativação, convite aceito ou edição de usuário não o retiram, e a pessoa, que recebeu erro ao pedir, ainda entra até a rotina rodar, se a falha ocorrer antes da desativação dos vínculos. A única exceção é cadastrar uma clínica depois do pedido (`POST /auth/register-clinica`), que retira a marca. Uma exclusão ainda em andamento também confere isso: os vínculos só são desativados depois de desfeitas as conexões com o Google e, se nesse intervalo a conta virar proprietária de clínica ativa, ela responde 409 (a mensagem de proprietário acima) sem apagar nem desativar nada; apenas as conexões com o Google já desfeitas precisam ser refeitas.

## 5. Convites

- `POST /api/usuarios` não muda e não revela se o e-mail já tem conta. O vínculo nasce pendente e sem `contaId`.
- `POST /auth/validar-token` (`ATIVACAO_CONTA`) passa a devolver `contaExistente` (true/false). `true` só quando a conta existe **e** aceita login por senha: a tela pede a senha atual (`senha`). Conta com `senhaBloqueada` ou e-mail sem conta dão `false`: a tela pede senha nova (`novaSenha`). Só quem recebeu o link no e-mail vê essa informação.
- `POST /auth/ativar-conta` `{ token, novaSenha?, senha? }` (com limite por IP e, com conta existente, 5 erros de senha em 15 minutos por conta, valendo para todos os links de convite dela, 429):
  - sem conta: `novaSenha` cria a Conta (e-mail confirmado) e vincula;
  - com conta: `senha` é a senha atual da conta (400 em `senha` "Senha incorreta." se errada) e vincula sem trocá-la;
  - conta com `senhaBloqueada`: `novaSenha` define a senha da conta, desbloqueia e encerra outras sessões.
  - Resposta: 200 `{ token, emailConfirmado }` na clínica do convite.
- Links antigos com `?c=` continuam valendo (o código é ignorado); os novos não levam mais `?c=` (seção 6).

## 6. Cadastro público de clínica (`POST /auth/register-clinica`)

Revisado após a análise do Arquiteto: nada é criado antes de a posse da conta estar provada.

- E-mail sem Conta: cria a Conta (e-mail a confirmar) e o vínculo de proprietário: 201 `{ token, emailConfirmado }`.
- E-mail com Conta e a senha da conta: cria a clínica já vinculada: 201 com o mesmo formato (o token traz `contaId` nos dois casos).
- E-mail com Conta e senha diferente (ou conta com `senhaBloqueada`): 400 em `adminPassword` "Este e-mail já tem conta no Bokka. Informe a senha da sua conta ou use Esqueci minha senha.". Nenhuma clínica, vínculo ou token. Cada erro conta no mesmo limite do login (10 por e-mail e 30 por IP em 15 minutos, 429), além do limite do cadastro.
- Concessão consciente: esta resposta revela que o e-mail tem conta, a quem tenta cadastrar com ele. É o preço de não criar clínica sem provar a posse; o limite do login torna a enumeração lenta.
- O vínculo "sem conta à espera de confirmação" deixou de existir (o e-mail `confirmar-vinculo-conta` foi removido).

Código da clínica (decisão do Wilson, 23/12): o campo sai do formulário e o sistema gera o código.

- `clinicaCodigo` passou a ser **opcional**. Ausente, nulo ou em branco: o código é gerado a partir de `clinicaNome`, em minúsculas, sem acento, com letras e números separados por hífen, cortado em 40 caracteres (ex.: "Clínica Sorriso & Cia." vira `clinica-sorriso-cia`). Nome com menos de 4 caracteres úteis ganha sufixo (`oi-k3m9`); nome sem letras nem números vira `clinica`.
- O índice único `codigo` de `clinicas` é criado na subida da aplicação (o auto-index está desligado). Com códigos repetidos no banco, a aplicação sobe sem o índice e registra no log, como erro, os códigos repetidos; o dry-run do script de migração conta esses códigos para conferir antes do deploy.
- Se o código gerado já existe, ganha um sufixo curto aleatório (`sorriso-7q2x`). A unicidade é garantida pelo índice único: duplicidade na gravação (cadastros simultâneos) gera outro sufixo e tenta de novo, até 5 vezes; esgotado (improvável), 409 "Não foi possível concluir o cadastro agora. Tente novamente.", sem deixar conta nova sobrando.
- Informado (clientes antigos): mesmas regras de antes, com mensagens neutras em `clinicaCodigo`: formato inválido, 400 "Dados de cadastro inválidos. Atualize a página e tente novamente."; já em uso (inclusive na corrida), 400 "Não foi possível concluir o cadastro com estes dados. Atualize a página e tente novamente.".
- A resposta não muda: 201 `{ token, emailConfirmado }`.

Código da clínica só no backend (decisão do Wilson, 23/12): o código continua existindo (campo, índice único, uso interno) e não muda depois de criado, mas não sai do backend nem aparece para o usuário.

- Não vai no token (claim `clinicaCodigo` removida) nem nas respostas: saiu de `clinicas[]` da seleção, de `GET /auth/minhas-clinicas`, de `POST /auth/validar-token` (convite, confirmação, redefinição), de `POST /auth/validar-codigo-recuperacao` e dos dados da clínica em Configurações (leitura e resposta da gravação).
- E-mails: o convite não mostra mais "Código da clínica para entrar". Nenhum modelo de e-mail exibe o código; o backend não gera PDF (recibos, relatórios e orçamentos são do frontend).
- Links novos dos e-mails não levam `?c=`: `/ativar-conta?token=`, `/confirmar-email?token=`, `/redefinir-senha?token=`, `/manter-conta?token=` e `/recuperar-senha` (alerta de senha alterada). O token de cada link basta: ele guarda o vínculo (`userId`, que pertence a uma clínica) ou a conta (`conta:<id>`). Links antigos com `?c=` continuam valendo: o parâmetro é só do frontend e o backend nunca o recebe.
- Entradas antigas seguem aceitas e ignoradas: `clinicaCodigo` no login e na recuperação de senha; `GET /auth/clinica-disponivel` continua respondendo para formulários antigos, com mensagem neutra.

## 7. Senha, e-mail e foto

- `POST /auth/recuperar-senha` `{ email }` (código ignorado): com Conta, um único e-mail com link e código de 6 dígitos. A redefinição vale para todas as clínicas, desbloqueia `senhaBloqueada` e encerra todas as sessões. Funciona também sem vínculo ativo. A resposta neutra não muda. O e-mail e o link não levam mais o código nem o nome da clínica. Para tokens da conta, `validar-token` e `validar-codigo-recuperacao` devolvem `clinicaNome` nulo (o nome da pessoa continua; o campo `clinicaCodigo` saiu das respostas, seção 6). Antes da migração, o vínculo sem Conta segue o fluxo anterior.
- `PUT /api/usuarios/me/senha`: confere e troca a senha da Conta e devolve o novo token da clínica atual. As sessões das outras clínicas caem.
- `PUT /auth/profile` `{ name, email, senhaAtual }`: trocar o e-mail exige `senhaAtual` (400 em `senhaAtual`; 5 erros em 15 minutos por conta, 429), conferida antes de dizer se o endereço está livre. A troca vale para a Conta e para todos os vínculos, pede a confirmação do novo endereço (`emailConfirmado` false e e-mail de confirmação), avisa o endereço antigo ("O e-mail da sua conta foi alterado - Bokka", com o novo mascarado), encerra as sessões de todas as clínicas e devolve o token novo. Um e-mail usado por outra conta é recusado. Só o nome não pede senha.
- `POST /auth/reenviar-confirmacao` (logado): vale para o titular de qualquer Conta com e-mail pendente, não só o dono. Limite de 3 pedidos em 15 minutos, somado em todas as clínicas da conta, e 10 por IP (429). Só age sobre o e-mail da própria sessão; e-mail já confirmado responde "Seu e-mail já está confirmado.". Quem não é dono recebe o e-mail neutro `confirmar-email-conta`, sem as boas-vindas de clínica nova. Vínculo sem conta (modelo anterior) segue só para o dono.
- `GET /api/usuarios/{id}/foto` continua exigindo que o vínculo seja da clínica do token (outro vínculo da mesma conta, em outra clínica, dá 404).
- Foto (`/api/usuarios/me/foto` e `/api/usuarios/{id}/foto`, mesmas rotas): a foto passa a ser da Conta (coleção `conta_fotos`) e aparece em todas as clínicas. Sem `contaId`, vale a de `usuario_fotos`. Vínculo sem acesso, pela regra do login (inativo ou com o cadastro de funcionário ou dentista inativo), responde 404 "Foto não cadastrada." e traz `fotoAtualizadaEm` nulo. O prazo de eliminação está na seção 4. Enviar ou remover a própria foto apaga também as cópias antigas em `usuario_fotos` de todos os vínculos da conta.
- **Credenciais só pelo titular (decisão do Wilson):** `PUT /api/usuarios/{id}` deixa de alterar senha e e-mail. `novaSenha` preenchida dá 400 em `novaSenha` "A senha só pode ser alterada pelo próprio usuário, em Meu perfil ou em Esqueci minha senha.". Um e-mail diferente do atual dá 400 em `email` "O e-mail só pode ser alterado pelo próprio usuário, em Meu perfil.". A exceção é o convite ainda não ativado: o dono pode corrigir o endereço, e o convite é reenviado para o novo. O dono continua convidando, mudando papel e permissões, desativando e reativando o vínculo. O Frontend tira os campos de senha e de e-mail da edição na tela de Usuários e mantém o e-mail editável só em convites pendentes.

## 8. Migração (etapa 4) e volta

`scripts/migracao-conta-unica.js` (mongosh). Dry-run por padrão; grava só com `APPLY=true` e `CONFIRM_DB=<banco>`; `SELFTEST=true` testa as regras. Idempotente e retomável (cada Conta guarda `migracao.vinculos`). Instruções no cabeçalho.

- E-mail com 1 vínculo com senha: cria a Conta copiando e-mail, hash, versão, confirmação e a foto mais recente, e grava `contaId`.
- E-mail com 2 ou mais vínculos com senha: cria uma Conta. Mesmo hash em todos: copia. Hashes diferentes (dúvida): `senhaBloqueada`, sem senha, e a pessoa redefine pelo e-mail (quem controla o e-mail passa a ver todas as clínicas).
- Convites pendentes não entram (ligam-se no aceite). E-mail que já tem Conta do sistema novo não é tocado.
- Conta sem vínculo ativo recebe `semVinculoAtivoDesde` = data da migração.
- Ao final, a conferência confirma que todo vínculo com senha tem Conta e quantos entram com a mesma senha ou precisam redefinir. Não imprime e-mails completos, senhas nem hashes.

A migração não apaga nada legado. Depois dela, `scripts/limpeza-fotos-usuarios.js` e a rotina diária eliminam fotos sem uso; numa volta ao JAR anterior, quem teve a cópia em `usuario_fotos` apagada aparece com as iniciais. Plano de volta: só reinstalar o JAR anterior. Toda troca de senha da Conta é espelhada em `User.password` de todos os vínculos, e contas novas já gravam o hash no vínculo, então cada vínculo entra com a senha atual da conta. E-mail e confirmação também são cópias mantidas. Quem estiver com `senhaBloqueada` volta a entrar com a senha antiga de cada clínica. Depois da migração (e depois de uma volta), todas as pessoas entram de novo uma vez. Backup pré-migração (mongodump) fica como segunda linha de defesa.

Ordem recomendada em produção: rodar o APPLY logo antes do deploy (o JAR anterior ignora os campos novos) e de novo logo depois (idempotente), para cobrir quem se cadastrou no intervalo.

## 9. Cenário local para testes de ponta a ponta

`scripts/cenario-conta-unica-local.js` cria, só na base local (recusa outras), as clínicas `cu-alfa` e `cu-beta` e contas `@bokka.local` com a senha `Bokka#2026`: uma clínica só, duas clínicas (escolha e troca), sem vínculo ativo (403), conta com senha bloqueada e conta com senha, ambas com convite pendente (`contaExistente` false e true). Os links de convite e o modo de rodar estão no cabeçalho do script. Pode rodar de novo: recria só o que é do cenário.
