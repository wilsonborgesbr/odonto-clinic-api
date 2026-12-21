# Contrato: dados da clínica e alteração de senha

## Nome da clínica na sessão

`clinicaNome` já vem no token (claim `clinicaNome`, junto de `clinicaCodigo`) desde o login. Depois de alterar o nome pelos dados da clínica, o token só muda no próximo login: a tela usa o `nome` devolvido pelo `PUT`.

## `GET /api/clinica/dados`

Qualquer usuário logado da clínica. Resposta 200:

```json
{ "codigo": "odontosul", "tipoPessoa": "PJ", "nome": "Odonto Sul", "razaoSocial": "Odonto Sul Ltda.",
  "cnpj": "11.222.333/0001-81", "cpf": null, "telefone": "(11) 4004-0019", "emailContato": "contato@odontosul.com.br",
  "endereco": { "cep": "...", "logradouro": "...", "numero": "...", "complemento": "...", "bairro": "...", "cidade": "...", "estado": "SP" } }
```

- `tipoPessoa`: `PF` (dentista autônomo, pessoa física) ou `PJ` (clínica com CNPJ). Conta antiga sem o campo: `PJ` se já tem CNPJ, senão `PF`.
- Em `PF`, `nome` é o "Nome do consultório"; `razaoSocial` e `cnpj` vêm nulos. Em `PJ`, `cpf` vem nulo.

## `PUT /api/clinica/dados`

Só proprietário ou sócio (outro perfil: 403 "Somente o proprietário ou sócio pode alterar os dados da clínica."). Corpo com os mesmos campos, sem `codigo` (o código de acesso não muda). Substitui os dados; campo vazio é removido (exceto `nome`). Resposta 200: os dados, no formato do `GET`.

- `PF`: grava `nome` e `cpf`; `cnpj` e `razaoSocial` são limpos ao salvar, mesmo se enviados.
- `PJ`: grava `nome`, `razaoSocial` e `cnpj`; `cpf` é limpo ao salvar.
- `telefone`, `emailContato` e `endereco`: comuns aos dois e opcionais.
- CPF e CNPJ são opcionais, mas, se informados, conferidos pelos dígitos e gravados formatados. Pessoa física não é bloqueada em nada; a exigência de CNPJ para NFS-e continua pela conta Asaas. O CRO continua no cadastro do dentista.

Erros 400 por campo (`{"mensagem": {"campo": "texto"}}`):

| Campo | Mensagem |
|---|---|
| `tipoPessoa` | "Selecione pessoa física ou pessoa jurídica." (ausente ou inválido) |
| `nome` | PJ: "Informe o nome da clínica." / "O nome da clínica deve ter no máximo 120 caracteres."; PF: "Informe o nome do consultório." / "O nome do consultório deve ter no máximo 120 caracteres." |
| `razaoSocial` | "A razão social deve ter no máximo 150 caracteres." |
| `cnpj` | "CNPJ inválido. Verifique os números digitados." |
| `cpf` | "CPF inválido. Verifique os números digitados." |
| `telefone` | a mensagem do cadastro (mesma regra de formato) |
| `emailContato` | "E-mail de contato inválido." |
| `endereco.*` | as validações do endereço já usadas nos cadastros |

O CNPJ e o CPF não precisam ser únicos entre clínicas (filiais podem compartilhar).

## `PUT /api/usuarios/me/senha`

Usuário logado, para a própria senha. Corpo: `{ "senhaAtual": "...", "novaSenha": "...", "confirmacao": "..." }`. Resposta 200 `{"mensagem": "Senha alterada com sucesso."}`; o e-mail de alerta de senha alterada é enviado, como na redefinição.

| Campo | Mensagem |
|---|---|
| `senhaAtual` | "Informe a senha atual." / "Senha atual incorreta." |
| `novaSenha` | "A senha deve ter entre 6 e 72 caracteres." (regra do cadastro e da redefinição) / o limite de 72 bytes da redefinição / "A nova senha deve ser diferente da atual." |
| `confirmacao` | "A confirmação não confere com a nova senha." |

- Limite: 5 tentativas com senha atual incorreta a cada 15 minutos por usuário; acima disso, 429 "Muitas tentativas. Aguarde alguns minutos e tente novamente.". O acerto zera a contagem.
- Outras sessões continuam válidas (o sistema não tem mecanismo de revogação de sessão; não foi criado um novo). Links de redefinição pendentes são invalidados.
