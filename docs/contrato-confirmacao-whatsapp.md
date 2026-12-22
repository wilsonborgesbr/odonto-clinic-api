# Contrato: confirmação pelo WhatsApp (fase 1, manual)

O frontend abre `https://wa.me/55<número>` com a mensagem pronta; o backend só registra que a confirmação foi enviada. Nenhum envio automático, nenhuma API externa.

## Campos no agendamento (só leitura)

`GET /api/agendamentos` e `GET /api/agendamentos/{id}` passam a trazer:

```json
{ "confirmacaoEnviadaEm": "2026-12-22T14:05:00", "confirmacaoEnviadaPor": "Ana Souza" }
```

- Nulos enquanto nada foi enviado. Enviados no `POST` ou no `PUT` do agendamento são ignorados.
- Mudar a data ou a hora de início no `PUT` limpa os dois campos (a mensagem enviada citava o horário antigo). Mudar o status, não.

## `POST /api/agendamentos/{id}/confirmacao-enviada`

Sem corpo. Permissão `AGENDAMENTOS` (a mesma de quem edita agendamentos).

- Grava `confirmacaoEnviadaEm` (agora) e `confirmacaoEnviadaPor` (nome do usuário logado). Idempotente: enviar de novo só atualiza a data e o autor.
- Resposta 200: o agendamento completo (formato do `GET`).
- Status diferente de `AGENDADO`: 409 `{"mensagem": "A confirmação só pode ser enviada para agendamentos com status Agendado."}`, sem gravar.
- Agendamento de outra clínica ou inexistente: 404 "Agendamento não encontrado.".
- Não muda o status: a recepção marca `CONFIRMADO` quando o paciente responder.
