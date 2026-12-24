# Contrato: dados da clínica e alteração de senha

## Nome da clínica na sessão

`clinicaNome` já vem no token (claim `clinicaNome`) desde o login. Depois de alterar o nome pelos dados da clínica, o token só muda no próximo login: a tela usa o `nome` devolvido pelo `PUT`.

## `GET /api/clinica/dados`

Qualquer usuário logado da clínica. Resposta 200:

```json
{ "tipoPessoa": "PJ", "denominacao": "CLINICA", "nome": "Odonto Sul", "razaoSocial": "Odonto Sul Ltda.",
  "cnpj": "11.222.333/0001-81", "cpf": null, "telefone": "(11) 4004-0019", "emailContato": "contato@odontosul.com.br",
  "endereco": { "cep": "...", "logradouro": "...", "numero": "...", "complemento": "...", "bairro": "...", "cidade": "...", "estado": "SP" } }
```

- `tipoPessoa`: `PF` (dentista autônomo, pessoa física) ou `PJ` (clínica com CNPJ). Conta antiga sem o campo: `PJ` se já tem CNPJ, senão `PF`.
- Em `PF`, `nome` é o "Nome do consultório"; `razaoSocial` e `cnpj` vêm nulos. Em `PJ`, `cpf` vem nulo.
- `denominacao`: `CLINICA` ou `CONSULTORIO`, sempre preenchida com o termo efetivo, que a tela usa nos textos. `PF` é sempre `CONSULTORIO`; `PJ` usa o valor escolhido e, sem escolha gravada, `CLINICA`. Não há migração: PJ existente continua `CLINICA`. O termo não vai no token.

## `PUT /api/clinica/dados`

Só proprietário ou sócio (outro perfil: 403 "Somente o proprietário ou sócio pode alterar os dados da clínica." ou "... do consultório.", conforme o termo efetivo gravado). Corpo com os mesmos campos do `GET`. Substitui os dados; campo vazio é removido (exceto `nome`). Resposta 200: os dados, no formato do `GET`.

- `PF`: grava `nome` e `cpf`; `cnpj` e `razaoSocial` são limpos ao salvar, mesmo se enviados.
- `PJ`: grava `nome`, `razaoSocial` e `cnpj`; `cpf` é limpo ao salvar.
- `telefone`, `emailContato` e `endereco`: comuns aos dois e opcionais.
- `denominacao` (opcional, `CLINICA` ou `CONSULTORIO`): em `PJ`, grava a escolha; ausente, nula ou vazia, mantém o valor gravado (tela antiga). Em `PF`, o valor gravado é apagado (se voltar a `PJ`, começa em `CLINICA`). Valor diferente dos dois: 400 no campo, nos dois tipos.
- CPF e CNPJ são opcionais, mas, se informados, conferidos pelos dígitos e gravados formatados. Pessoa física não é bloqueada em nada; a exigência de CNPJ para NFS-e continua pela conta Asaas. O CRO continua no cadastro do dentista.

Erros 400 por campo (`{"mensagem": {"campo": "texto"}}`):

| Campo | Mensagem |
|---|---|
| `tipoPessoa` | "Selecione pessoa física ou pessoa jurídica." (ausente ou inválido) |
| `denominacao` | "Selecione clínica ou consultório." (valor inválido) |
| `nome` | "Informe o nome da clínica." / "O nome da clínica deve ter no máximo 120 caracteres."; ou "do consultório" nas duas, conforme o termo que valerá após salvar: `PF` é consultório; `PJ` usa a `denominacao` enviada, ou a gravada se ausente, e sem nenhuma, clínica |
| `razaoSocial` | "A razão social deve ter no máximo 150 caracteres." |
| `cnpj` | "CNPJ inválido. Verifique os números digitados." |
| `cpf` | "CPF inválido. Verifique os números digitados." |
| `telefone` | a mensagem do cadastro (mesma regra de formato) |
| `emailContato` | "E-mail de contato inválido." |
| `endereco.*` | as validações do endereço já usadas nos cadastros |

O CNPJ e o CPF não precisam ser únicos entre clínicas (filiais podem compartilhar).

## `PUT /api/usuarios/me/senha`

Usuário logado, para a própria senha. Corpo: `{ "senhaAtual": "...", "novaSenha": "...", "confirmacao": "..." }`. Resposta 200 `{"mensagem": "Senha alterada com sucesso.", "token": "<JWT novo>"}`: o frontend troca o token guardado por este, e a sessão atual continua. O e-mail de alerta de senha alterada é enviado, como na redefinição.

| Campo | Mensagem |
|---|---|
| `senhaAtual` | "Informe a senha atual." / "Senha atual incorreta." |
| `novaSenha` | "A senha deve ter entre 6 e 72 caracteres." (regra do cadastro e da redefinição) / o limite de 72 bytes da redefinição / "A nova senha deve ser diferente da atual." |
| `confirmacao` | "A confirmação não confere com a nova senha." |

- Limite: 5 tentativas com senha atual incorreta a cada 15 minutos por usuário; acima disso, 429 "Muitas tentativas. Aguarde alguns minutos e tente novamente.". O acerto zera a contagem.
- Links de redefinição pendentes são invalidados.

## Encerramento das outras sessões (v2)

- O usuário tem `versaoSessao` (ausente vale 0), gravada no JWT como claim `versaoSessao` (token antigo sem a claim vale 0).
- O filtro de segurança já lê o usuário a cada requisição; compara as duas versões sem consulta extra. Versão diferente: rota protegida responde 401 `{"mensagem": "Sessão encerrada. Entre novamente."}` (o frontend já trata 401 como sessão expirada); rota pública segue normal. Sem token, o 403 de antes não muda.
- Incrementam a versão: alterar a própria senha (`PUT /api/usuarios/me/senha`, que devolve o token novo), redefinir pelo link do e-mail (`POST /api/auth/redefinir-senha`) e o proprietário ou sócio trocar a senha de um usuário por Usuários e permissões (`PUT /api/usuarios/{id}` com nova senha), inclusive a própria: nesse caso a resposta não traz token e a próxima requisição recebe 401, então o frontend deve pedir novo login logo após salvar a própria senha por essa tela. O incremento é sempre um `$inc` atômico.
- Ticket de seleção de clínica (login com a mesma senha em mais de uma clínica): guarda a versão de cada conta; se a senha mudou antes da escolha, `POST /auth/selecionar-clinica` responde 401 como ticket inválido.

## Preenchimento automático (v2)

- Cadastro (`register-clinica`): com CNPJ, `tipoPessoa` = `PJ`; sem CNPJ, `PF`.
- Assinatura (`POST` da contratação): o `cpfCnpj` do pedido preenche o documento da clínica só se ela não tiver CPF nem CNPJ (11 dígitos: `cpf` e `PF`; 14: `cnpj` e `PJ`). Telefone e e-mail do pedido preenchem `telefone` e `emailContato` só se estiverem vazios. Nada que já existe é sobrescrito.
- `tipoPessoa` chega ao frontend pelo `GET /api/clinica/dados` (aberto a todo logado), que já existe; o token não muda.

## Denominação nos textos do backend (v3)

O termo efetivo (`Clinica.denominacaoEfetiva()`) define as frases dos e-mails do local (confirmação do e-mail do proprietário, convite, redefinição e alerta de senha alterada, HTML e texto) e das mensagens: "já cadastrado nesta clínica/neste consultório", assinatura suspensa ou cancelada, Asaas, logotipo e dados. As frases são prontas por termo ("da clínica"/"do consultório", "nesta"/"neste"). E-mails da conta que tratam de vários locais continuam com "clínica" no sentido geral.
