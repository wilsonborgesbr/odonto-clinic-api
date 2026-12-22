# Contrato: fotos de dentistas, funcionários e pacientes

Substitui as fotos guardadas só no navegador. Mesmas regras da foto de perfil (`docs/contrato-foto-perfil.md`): PNG, JPEG ou WebP conferidos pela assinatura do arquivo, até 500 KB (o frontend reduz antes, com `lib/fotoPerfil.ts`), resposta binária com `Cache-Control: no-cache, private`. Com `?v=<versão>` (o `fotoAtualizadaEm`) a resposta vem com `Cache-Control: max-age=31536000, private, immutable` (o navegador guarda por um ano, e a versão muda a cada envio); sem `?v=` ou com `?v=` vazio, `no-cache, private`. O logotipo da clínica não muda. WebP real de 320 px (VP8) conferido nos testes.

## Rotas

| Cadastro | Rotas | Permissão | Onde fica |
|---|---|---|---|
| Dentista | `GET`, `PUT`, `DELETE /api/dentistas/{id}/foto` | `DENTISTAS` (leitura também com `AGENDAMENTOS`) | MongoDB, coleção `cadastro_fotos` |
| Funcionário | `GET`, `PUT`, `DELETE /api/funcionarios/{id}/foto` | `FUNCIONARIOS` | MongoDB, coleção `cadastro_fotos` |
| Paciente | `GET`, `PUT`, `DELETE /api/pacientes/{id}/foto` | `PACIENTES` (leitura também com `AGENDAMENTOS` e `ODONTOGRAMA`, como a ficha) | armazenamento de arquivos (local ou R2) |

- `GET`: 200 com a imagem; sem foto: 404 `{"mensagem": "Foto não cadastrada."}`.
- `PUT`: `multipart/form-data` com o campo `arquivo`; 200 `{ "tipo", "tamanhoBytes", "atualizadoEm" }`. Erros 400 em `arquivo` com as mesmas mensagens da foto de perfil.
- `DELETE`: 204, também quando não havia foto.
- Cadastro inexistente ou de outra clínica: 404 com a mensagem do cadastro (ex.: "Paciente não encontrado."). Cadastro inativo: leitura e remoção permitidas; envio recusado com 404.
- `cadastro_fotos`: id `<tipo>:<idDoCadastro>` (`DENTISTA` ou `FUNCIONARIO`), com `clinicaId`.

## Campo `fotoAtualizadaEm` (só leitura)

Data e hora (Brasília) do último envio da foto; `null` sem foto. Vem na listagem e no detalhe de dentistas, funcionários e pacientes, e no usuário (`GET /api/usuarios/me` e lista de usuários). É o mesmo valor de `atualizadoEm` da resposta do `PUT`; o `DELETE` volta a `null`. Ignorado se enviado no cadastro ou na edição.

Uso no frontend: só pedir a imagem quando o campo não for `null`, e usá-lo como versão no endereço (ex.: `/api/pacientes/{id}/foto?v=<fotoAtualizadaEm>`), evitando um `GET` por linha e imagem desatualizada no cache.

## Resumo de pacientes da agenda

`GET /api/pacientes/resumo?ids=...` (mesma permissão de antes: `PACIENTES`, `AGENDAMENTOS` ou `AUDITORIA_FINANCEIRA`; até 200 ids; ids de outra clínica não aparecem) devolve, por paciente:

```json
[{ "id": "...", "nomeCompleto": "...", "pacienteCelular": "11987654321", "fotoAtualizadaEm": "2026-12-22T10:30:00" }]
```

`pacienteCelular` é o `telefoneCelular` do cadastro (`null` se vazio), o mesmo já exibido na listagem de pacientes para essas permissões. `fotoAtualizadaEm` segue a regra acima. Com isso a agenda não precisa de `GET /api/pacientes/{id}` por agendamento.

## Fotos de pacientes: armazenamento de arquivos

A interface `ArmazenamentoArquivos` (gravar, ler, apagar por chave) tem duas implementações:

- **local** (padrão): pasta do disco, `BOKKA_ARQUIVOS_PASTA` (padrão `./dados/arquivos`, só para desenvolvimento e testes). **Em produção no modo local**, a pasta deve ser absoluta, persistente e fora do diretório do JAR (ex.: `/var/lib/bokka/arquivos`), com o usuário do serviço como dono (`chmod 700`) e incluída no backup; caso contrário, as fotos se perdem a cada publicação.
- **r2**: qualquer serviço compatível com S3, ativado só com `bokka.arquivos.tipo=r2`.

Chave do objeto: `clinicas/<clinicaId>/pacientes/<pacienteId>/foto`. O tipo da imagem é gravado nos metadados do objeto. O backend lê e serve a imagem: o bucket é privado e nenhuma URL do bucket chega ao navegador.

O objeto só é apagado quando a foto é removida (`DELETE /api/pacientes/{id}/foto`) ou, no futuro, na eliminação definitiva do paciente. Inativar o paciente não apaga a foto: reativado, ele volta com ela, como os demais dados. O mesmo vale para dentistas e funcionários.

## Produção com Cloudflare R2 (plano separado, a aprovar pelo Wilson)

Nada é criado agora. Para ativar será preciso:

1. Criar o bucket privado (ex.: `bokka-arquivos`), sem domínio público e sem acesso público.
2. Criar um token de API do R2 com permissão "Object Read & Write" **somente nesse bucket**, e guardar o Access Key ID e o Secret Access Key.
3. Na VPS, criar `/etc/bokka/r2.env` com dono `root` e `chmod 600`, referenciado no `bokka.service` por `EnvironmentFile=/etc/bokka/r2.env`. Os segredos ficam **só** nesse arquivo, nunca como argumento no `ExecStart` (argumentos aparecem em `ps` e no `systemctl status`):
   ```
   BOKKA_ARQUIVOS_TIPO=r2
   BOKKA_R2_ENDPOINT=https://<accountId>.r2.cloudflarestorage.com
   BOKKA_R2_BUCKET=bokka-arquivos
   BOKKA_R2_ACCESS_KEY=...
   BOKKA_R2_SECRET_KEY=...
   ```
4. `systemctl daemon-reload`, reiniciar o serviço e testar o envio de uma foto. Com `BOKKA_ARQUIVOS_TIPO=r2` e alguma variável faltando, o serviço não sobe e o log cita só o nome da variável.
5. Se já houver fotos de pacientes na pasta local, copiá-las para o bucket antes da troca (mesmas chaves).

Sem `BOKKA_ARQUIVOS_TIPO=r2`, a produção usa a pasta local. As chaves nunca aparecem em log nem em resposta. Falha ou lentidão do R2 (conexão 5 s, leitura 10 s, 2 tentativas) responde 503 "Não foi possível acessar o armazenamento de fotos. Tente novamente em instantes."
