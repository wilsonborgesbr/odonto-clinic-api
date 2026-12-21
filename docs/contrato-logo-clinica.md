# Contrato: logotipo da clínica

Logotipo usado no cabeçalho dos PDFs de relatório. Fica no MongoDB, numa coleção própria (`clinica_logos`, uma por clínica), fora do JSON da clínica. Sem serviço externo.

## `GET /api/clinica/logo`

Qualquer usuário logado da clínica. Resposta 200 com a imagem (corpo binário), `Content-Type` `image/png` ou `image/jpeg` e `Cache-Control: no-cache`. Sem logotipo: 404 `{"mensagem": "Logotipo não cadastrado."}`. Cada clínica só vê o próprio.

## `PUT /api/clinica/logo`

Só proprietário ou sócio. `multipart/form-data` com o campo `arquivo`. Substitui o logotipo atual.

- Formatos: PNG ou JPEG, conferidos pelo conteúdo (assinatura do arquivo), não pela extensão nem pelo tipo informado. SVG, GIF, WebP e outros são recusados.
- Tamanho: até 500 KB (o frontend reduz a imagem antes, lado maior até 600 px).
- Resposta 200: `{ "tipo": "image/png", "tamanhoBytes": 48213, "atualizadoEm": "2026-12-21T10:15:00" }`.

Erros 400 no campo `arquivo`:

| Mensagem | Quando |
|---|---|
| "Selecione o arquivo do logotipo." | sem arquivo ou arquivo vazio |
| "Formato não aceito. Envie uma imagem PNG ou JPEG." | conteúdo que não é PNG nem JPEG |
| "O logotipo deve ter no máximo 500 KB." | acima de 500 KB |

Outro perfil: 403 "Somente o proprietário ou sócio pode alterar o logotipo da clínica.".

## `DELETE /api/clinica/logo`

Só proprietário ou sócio (mesmo 403). Remove o logotipo; 204 (também quando não havia). Depois disso o `GET` responde 404 e o PDF volta ao logotipo do Bokka.
