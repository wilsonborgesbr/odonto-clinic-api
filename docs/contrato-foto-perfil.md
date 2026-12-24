# Contrato: foto de perfil do usuário

Mesmo padrão do logotipo da clínica (`docs/contrato-logo-clinica.md`). Fica no MongoDB, na coleção própria `usuario_fotos` (id = id do usuário, com `clinicaId`), fora do JSON do usuário. Substitui a foto guardada só no navegador.

Com a conta única, a foto passa a ser da conta (coleção `conta_fotos`); `usuario_fotos` vale só para o vínculo sem conta (`docs/contrato-conta-unica.md`, seção 7).

## `GET /api/usuarios/me/foto` e `GET /api/usuarios/{id}/foto`

Qualquer usuário logado. `me` é a própria foto; `{id}` é a de outro usuário **da mesma clínica** (avatar na lista de usuários e no topo). Resposta 200 com a imagem (corpo binário), `Content-Type` `image/png`, `image/jpeg` ou `image/webp` e `Cache-Control: no-cache, private`. Com `?v=<versão>` (o `fotoAtualizadaEm`) a resposta vem com `Cache-Control: max-age=31536000, private, immutable` (o navegador guarda por um ano, e a versão muda a cada envio); sem `?v=` ou com `?v=` vazio, `no-cache, private`. O logotipo da clínica não muda. Sem foto, usuário inexistente, de outra clínica ou com o vínculo sem acesso: 404 `{"mensagem": "Foto não cadastrada."}`.

## `PUT /api/usuarios/me/foto`

O próprio usuário, só a própria foto (não existe rota para alterar a de outra pessoa). `multipart/form-data` com o campo `arquivo`. Substitui a foto atual.

- Formatos: PNG, JPEG ou WebP, conferidos pela assinatura do arquivo, não pela extensão nem pelo tipo informado.
- Tamanho: até 500 KB (o frontend reduz a imagem antes).
- Resposta 200: `{ "tipo": "image/webp", "tamanhoBytes": 48213, "atualizadoEm": "2026-12-22T10:15:00" }`.

Erros 400 no campo `arquivo`:

| Mensagem | Quando |
|---|---|
| "Selecione o arquivo da foto." | sem arquivo ou arquivo vazio |
| "Formato não aceito. Envie uma imagem PNG, JPEG ou WebP." | outro conteúdo |
| "A foto deve ter no máximo 500 KB." | acima de 500 KB |

## `DELETE /api/usuarios/me/foto`

Remove a própria foto; 204 (também quando não havia). Depois disso o `GET` responde 404 e o avatar volta às iniciais. Com conta única, enviar ou remover apaga também as cópias antigas em `usuario_fotos`.

## Eliminação da foto de usuários removidos

- Ao inativar o usuário ou o cadastro de funcionário ou dentista dele, a clínica deixa de ver a foto na hora: `GET` responde 404 e `fotoAtualizadaEm` vem nulo na lista. Ao inativar o usuário, a cópia daquele vínculo em `usuario_fotos` também é apagada.
- Após 30 dias sem vínculo ativo em nenhuma clínica, a rotina diária apaga a foto da conta. Quem continua ativo em outra clínica não perde a foto.
- A exclusão da conta apaga a foto na hora.
- Cópias de segurança anteriores ainda contêm a foto até expirarem (`docs/backup-banco.md`).
