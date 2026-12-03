# Contrato: pagar fatura com Pix ou boleto dentro do Bokka

`GET /api/assinatura/faturas/{id}/pagamento`

- `{id}`: o `id` da fatura, o mesmo de `GET /api/assinatura/faturas` (`content[].id`) e o `paymentId` de `POST /api/assinatura/assinar`. Exemplo: `pay_080225913252`.
- Autenticação: JWT normal. Só o **proprietário** ou o **sócio** da clínica dona da fatura.
- Funciona mesmo com a clínica bloqueada (402 no resto do sistema), porque é por aqui que ela paga.
- O cartão não muda: continua abrindo o `invoiceUrl` (página do Asaas). Nada de dado de cartão passa por esta rota.

## 200 OK

```json
{
  "id": "pay_080225913252",
  "valor": 119.90,
  "status": "PENDING",
  "dueDate": "2026-12-05",
  "invoiceUrl": "https://www.asaas.com/i/080225913252",
  "pix": {
    "encodedImage": "iVBORw0KGgoAAAANSUhEUgAA...",
    "payload": "00020101021226820014br.gov.bcb.pix2560...",
    "expirationDate": "2027-12-05T23:59:59"
  },
  "boleto": {
    "identificationField": "00190000090275928800021932978170187890000005000",
    "barCode": "00191878900000050000000002759288002193297817",
    "nossoNumero": "6543",
    "bankSlipUrl": "https://www.asaas.com/b/pdf/080225913252"
  }
}
```

| Campo | Tipo | Observação |
|---|---|---|
| `id` | string | id da fatura no Asaas |
| `valor` | número | em reais |
| `status` | string | `PENDING` (aguardando) ou `OVERDUE` (vencida); só faturas em aberto chegam aqui |
| `dueDate` | string `yyyy-MM-dd` | vencimento |
| `invoiceUrl` | string | página do Asaas: **cartão** e qualquer forma que não veio abaixo |
| `pix` | objeto ou `null` | `null` quando o Asaas não oferece Pix para a fatura |
| `pix.encodedImage` | string ou `null` | PNG do QR Code em base64, **sem** o prefixo. Usar `src="data:image/png;base64," + encodedImage`. Se vier `null`, mostrar só o copia e cola |
| `pix.payload` | string | Pix copia e cola (botão "copiar"). Sempre presente quando `pix` não é `null` |
| `pix.expirationDate` | string `yyyy-MM-ddTHH:mm:ss` ou `null` | validade do QR Code, como o Asaas envia (sem fuso). `null` se vier num formato inesperado |
| `boleto` | objeto ou `null` | `null` quando o Asaas não oferece boleto para a fatura |
| `boleto.identificationField` | string | linha digitável, só dígitos (formatar na tela se quiser). Sempre presente quando `boleto` não é `null` |
| `boleto.barCode` | string ou `null` | código de barras, 44 dígitos |
| `boleto.nossoNumero` | string ou `null` | número do boleto no banco |
| `boleto.bankSlipUrl` | string ou `null` | PDF do boleto (no domínio do Asaas). Pode vir `null` em fatura antiga; a linha digitável vale igual |

Quando `pix` ou `boleto` vêm `null`:
- o Asaas não oferece aquela forma para a fatura; ou
- aquela consulta falhou (Asaas lento ou fora do ar) enquanto a outra funcionou. A resposta continua 200 com a que veio;
- fatura que já está no cartão (`billingType` `CREDIT_CARD` no Asaas): os dois vêm `null` sem consultar o Asaas, e o pagamento segue pelo `invoiceUrl`.

Se os dois vierem `null`, mostrar só o botão do `invoiceUrl`.

As duas consultas ao Asaas são feitas em paralelo, com prazo total de 22 s (abaixo dos 30 s do `API_TIMEOUT_MS` do Frontend).

## Erros (formato padrão `ErroPadrao`, texto em `mensagem`)

| Status | `mensagem` | Quando |
|---|---|---|
| 401/403 | (padrão do login) | sem token |
| 403 | `Somente o proprietário ou sócio pode gerenciar a assinatura.` | usuário que não é dono/sócio |
| 404 | `Fatura não encontrada.` | id inexistente ou de outra clínica |
| 409 | `Esta fatura não está mais em aberto. Atualize a página para ver a situação atual.` | fatura já paga, estornada ou removida. Recarregar `GET /api/assinatura` e `GET /api/assinatura/faturas` |
| 503 | `O serviço de pagamento está indisponível no momento. Tente novamente em alguns minutos.` | nenhuma das duas formas veio e pelo menos uma falhou por indisponibilidade (Asaas fora do ar, lento, limite de requisições 429). Sugestão: oferecer o `invoiceUrl` que a tela já tem da listagem |

## Como o Frontend deve usar

1. O `{id}` vem da lista de faturas (`GET /api/assinatura/faturas`, campo `content[].id` das faturas com `status` `PENDING` ou `OVERDUE`) ou do `paymentId` devolvido por `POST /api/assinatura/assinar`. O resumo (`GET /api/assinatura`) **não** traz o id da fatura, só o `ultimaInvoiceUrl`. Para o banner de "pagar agora", buscar a lista de faturas e usar a primeira em aberto. Chamar esta rota quando o dono abrir "Pagar".
2. Mostrar abas ou blocos: **Pix** (QR + copia e cola), **Boleto** (linha digitável + "baixar PDF"), **Cartão** (botão que abre o `invoiceUrl`).
3. Não liberar nada na tela só porque o QR foi mostrado. O acesso é liberado pelo backend quando o Asaas confirma o pagamento (webhook). Depois de pagar, atualizar `GET /api/assinatura` (polling leve, por exemplo a cada 5 a 10 s enquanto a tela do Pix estiver aberta, ou um botão "Já paguei").
4. Buscar de novo em vez de guardar: se o valor ou o vencimento mudarem, o Asaas gera QR e linha digitável novos.
