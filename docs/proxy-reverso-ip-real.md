# IP real do cliente atrás do Nginx e da Cloudflare

Os limites por IP (login, cadastro, recuperação de senha, rotas de token de e-mail) usam o IP que o Tomcat entrega ao Spring. Esse IP só é confiável se o caminho até o backend for o esperado: **Cliente → Cloudflare → Nginx (na própria VPS) → backend em 127.0.0.1**.

## O que o backend faz

`application.properties`:

```
server.forward-headers-strategy=native
server.tomcat.remoteip.internal-proxies=127.0.0.0/8, ::1/128
```

- Só uma conexão vinda do loopback (o Nginx da mesma máquina) pode informar o IP do cliente pelo `X-Forwarded-For`.
- Vindo de qualquer outro endereço (inclusive rede privada), o `X-Forwarded-For` é ignorado e vale o IP da conexão. Um `X-Forwarded-For` forjado não muda o IP do limite.
- O Tomcat lê o `X-Forwarded-For` da direita para a esquerda e para no primeiro endereço que não é proxy confiável. Por isso o último valor do cabeçalho tem de ser o IP real do cliente.

## O que o Nginx da VPS precisa ter (conferir no deploy, sem alterar nada agora)

1. **IP real só a partir da Cloudflare** (módulo `ngx_http_realip_module`):

   ```nginx
   # uma linha por faixa publicada em https://www.cloudflare.com/ips/ (IPv4 e IPv6)
   set_real_ip_from 173.245.48.0/20;
   # ... demais faixas da Cloudflare ...
   real_ip_header CF-Connecting-IP;
   ```

   Nada além das faixas da Cloudflare em `set_real_ip_from`. Assim `$remote_addr` passa a ser o IP do cliente, e quem tentar falar direto com a VPS não consegue se passar por outro IP.

2. **Repassar o IP ao backend sobrescrevendo o cabeçalho**:

   ```nginx
   proxy_set_header X-Forwarded-For $remote_addr;
   proxy_set_header X-Forwarded-Proto $scheme;
   proxy_set_header Host $host;
   ```

   Prefira `$remote_addr` a `$proxy_add_x_forwarded_for`: assim o cabeçalho chega com um valor só, o IP real, sem o que o cliente tenha enviado.

3. **O backend escuta só no loopback** (`proxy_pass http://127.0.0.1:8080`), e a porta 8080 não fica aberta para fora no firewall.

## Como conferir depois do deploy

- Duas chamadas seguidas a `POST /auth/confirmar-email` com tokens inválidos e `X-Forwarded-For` diferentes, feitas de fora: o limite (20 a cada 15 minutos) deve contar as duas no mesmo IP.
- Os logs do Nginx devem mostrar o IP do cliente, não os da Cloudflare.
- Se a lista de faixas da Cloudflare mudar, atualizar `set_real_ip_from`.

## Monitoramento: `GET /api/public/saude`

- Pública, sem login e sem assinatura: os filtros de token e de assinatura não rodam nessa rota (nem com o caminho codificado, como `/api/public/%73aude`). Um `Authorization` enviado junto é ignorado, então o monitor pode mandar o mesmo cabeçalho das outras chamadas.
- `200 {"status":"UP"}` se o Mongo respondeu ao ping em até 2 segundos; senão `503 {"status":"DOWN"}`, inclusive com o Mongo fora do ar (nunca 500).
- O resultado vale por 5 segundos e chamadas simultâneas aguardam o mesmo ping. Ninguém espera mais de 2 segundos contados do início do ping, e um ping que responde depois desse prazo conta como DOWN.
- Ao desligar o backend, a verificação para junto e a rota passa a responder DOWN.
