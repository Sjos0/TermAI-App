# Conexão Tailscale-first (Issue #39)

A partir da decisão registrada em 2026-12-24 na Issue #39, o caminho **principal** de conexão do TermAI App passa a ser a **rede privada Tailscale**, usando o endereço **HTTPS MagicDNS** da tailnet (`https://<host>.<tailnet>.ts.net`) ou IP privado Tailscale (`100.64.0.0/10` / `fd7a:115c:a1e0::/48`), **sem exigir código de pareamento ou login**.

## Fluxo principal vs. reserva

| Caminho | Quando usar | Requisito |
| --- | --- | --- |
| **Principal (Tailscale / MagicDNS)** | Aparelho e servidor na mesma tailnet | URL `https://*.ts.net` (ou IP privado Tailscale) com certificado TLS válido; **sem código** |
| **Reserva (código de pareamento)** | Fora da tailnet ou sem acesso privado direto | Código único (ver PR #40), sem bloquear nem complicar o fluxo principal |

## Premissa de segurança

- O gateway/servidor **só confia sem código** em conexões originadas dentro da rede privada Tailscale autorizada (`100.64.0.0/10`, `fd7a:115c:a1e0::/48`) ou loopback local (`127.0.0.1` / `::1`).
- Esse modo **nunca** deve ser exposto como confiança irrestrita em rede pública: conexões detectadas fora da tailnet são rejeitadas com `403 outside_tailnet` (ou exigem o caminho reserva com código).
- **HTTPS estrito:** o app não aceita `http://` no caminho principal e **não desativa validação de certificado TLS**. Erros de certificado (`TLS_CERTIFICATE_INVALID`, `TLS_HOSTNAME_MISMATCH`) são exibidos separadamente de falhas de rede ou autenticação.
- **Multiusuário por tailnet:** servidores, dispositivos e sessões são isolados por `tailnetId`; requisições entre tailnets diferentes são negadas (`403 cross_tailnet`).
- **Logs e segredos:** nenhum token, chave, senha ou código é registrado em logs ou código.

## Migração segura

Configurações legadas (URL/token anteriores) são preservadas em `fallbackSnapshot` por `TailnetSessionManager.migrateLegacyConnection`, sem apagar dados existentes do usuário.
