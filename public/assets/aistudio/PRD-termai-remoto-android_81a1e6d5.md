# PRD — TermAI Remoto (app Android leve de controle remoto do TermAI)

Versão 1 — 2026-12-19. Dono: Samuel. Construção: interface no Stitch → exportação direta para o Google AI Studio → framework Android selecionado → este PRD enviado. Depois: GitHub (compilação e releases do APK).

## 1. O que é

App Android nativo, leve, que funciona como **controle remoto do TermAI** (harness de agentes em Lua, leve, que roda fora do celular — neste ambiente ou na VPS de Samuel). O celular é só a tela e o teclado: quem pensa e executa é o TermAI no servidor. O app conversa com uma ponte HTTP do TermAI.

Não é um agente rodando no celular. Não roda modelo local. Não embute Termux, PRoot nem runtime Linux.

## 2. Aparelho-alvo (inegociável)

- Moto G8 Play: **Android 10 (API 29)**, processador **armv7 / armeabi-v7a (32 bits)**, pouca RAM e pouco armazenamento.
- `minSdk 26` (Android 8) ou no máximo 29; `targetSdk` atual da loja não é exigência (distribuição por APK direto via GitHub Releases).
- ABI: incluir `armeabi-v7a` obrigatoriamente; `arm64-v8a` opcional. Nenhuma biblioteca nativa só-64-bits.
- APK final: meta **≤ 15 MB**. RAM em uso: meta **≤ 80 MB**. Sem serviço em segundo plano permanente; sem wake lock contínuo.
- Kotlin nativo, Jetpack Compose leve ou Views — o que gerar APK menor. Sem framework híbrido (nada de React Native, Flutter, Electron, WebView como app inteiro).

## 3. Arquitetura

```
[App Android] --HTTPS/HTTP + token--> [Ponte do TermAI] --> [TermAI (Lua)]
   celular                              servidor            servidor
```

- A ponte expõe API JSON simples (contrato na seção 6). O app guarda: URL da ponte + token de acesso (configurável na tela de conexão, guardado cifrado no aparelho).
- Streaming de resposta por SSE (Server-Sent Events) ou polling curto — o que a ponte suportar; o app deve mostrar texto chegando aos poucos, com indicador de "pensando".
- Offline: sem rede, o app mostra as conversas já baixadas (cache local leve, SQLite/Room ou arquivo) e avisa que está sem conexão, sem travar.

## 4. Telas (interface criada no Stitch, exportada para o AI Studio)

1. **Conexão** (primeira abertura): campo URL da ponte, campo token, botão "Conectar e testar". Mostra estado: conectado / erro com motivo em português simples. Depois de conectado, não aparece de novo (fica em Configurações).
2. **Conversas** (início): lista de sessões do TermAI (título, última mensagem, hora), botão nova conversa, puxar para atualizar. Toque abre o chat.
3. **Chat**: mensagens em bolhas (Samuel à direita, TermAI à esquerda), markdown básico (negrito, código, listas), linha compacta quando o TermAI usa ferramenta ("usou Read", "usou Exec"), campo de texto com botão enviar, botão parar durante a geração. Comandos com `/` passam direto para o TermAI.
4. **Aprovações**: quando o TermAI pedir aprovação de ação, cartão no chat com o que ele quer fazer e botões **Aprovar** / **Recusar**. Nada executa sem toque.
5. **Modelos**: lista de provedores/modelos configurados no TermAI, modelo primário marcado, trocar primário com um toque (reflete no TermAI via ponte). Sem campo de chave de API no app — chave nunca passa pelo celular.
6. **Configurações**: URL/token da ponte, testar conexão, tema claro/escuro, tamanho da fonte, limpar cache, versão do app, verificar atualização (link para a release no GitHub).

Visual: tema escuro por padrão, azul como cor de destaque (identidade do Ameno/TermAI), fonte do sistema, sem imagens pesadas, ícones vetoriais.

## 5. Comportamento

- Enviar mensagem: aparece na hora na tela (otimista), com estado "enviando"; erro de rede mostra "tentar de novo" sem perder o texto.
- Resposta longa: rolagem automática só se Samuel estiver no fim da conversa; se ele rolou para cima, mostra botão "ir para o fim".
- Troca de sessão não mistura mensagens; cada conversa tem seu histórico.
- App em segundo plano não mantém conexão aberta; ao voltar, reconecta e busca o que perdeu.
- Notificação local opcional quando uma resposta longa termina com o app em segundo plano (sem push de servidor na v1).

## 6. Contrato da ponte (API que o app consome)

Base: URL configurável. Autenticação: header `Authorization: Bearer <token>` em tudo. JSON UTF-8.

- `GET /health` → `{ok:true, termai:"versão"}`
- `GET /sessions` → lista `{id, title, updated_at, preview}`
- `POST /sessions` → cria sessão, retorna `{id}`
- `GET /sessions/{id}/messages` → lista `{role, content, created_at, tool?}`
- `POST /sessions/{id}/messages` `{content}` → inicia geração; resposta em SSE: eventos `token`, `tool`, `approval_request`, `done`, `error`
- `POST /sessions/{id}/stop` → para a geração
- `POST /approvals/{id}` `{approved:true|false}`
- `GET /models` → `{providers:[{name, models:[{id, primary}]}]}`
- `POST /models/primary` `{provider, model}`

Se a ponte real divergir, o app concentra as chamadas numa camada única (`TermaiApi`) para ajustar num lugar só. **Nenhuma chave de provedor de IA no app ou no APK.**

## 7. Segurança

- Token da ponte guardado com EncryptedSharedPreferences (ou Keystore).
- Sem analytics, sem telemetria, sem SDK de anúncio.
- Permissões mínimas: INTERNET e, opcional, POST_NOTIFICATIONS. Nada de contatos, arquivos, microfone ou localização na v1.
- Log do app nunca imprime token nem conteúdo de conversa.

## 8. Fora do escopo da v1

- Rodar TermAI ou modelo dentro do celular.
- Voz (falar/ouvir), anexos de arquivo/imagem, push de servidor.
- Publicação na Play Store (distribuição: APK nas releases do GitHub de Samuel).
- Editar skills/arquivos do TermAI pelo app (só leitura de modelos na v1).

## 9. Critérios de pronto da v1

1. Instala e abre no Moto G8 Play (Android 10, armv7) sem erro.
2. Conecta na ponte com URL+token e mostra estado real.
3. Lista sessões, abre conversa, envia mensagem e recebe resposta em streaming.
4. Aprovação aparece e só executa com toque.
5. Troca de modelo primário reflete no TermAI.
6. APK ≤ 15 MB; RAM em uso ≤ 80 MB medidos no aparelho.
7. Sem rede: abre, mostra cache e avisa, sem travar.

## 10. Fluxo de construção (definido por Samuel em 2026-12-19)

1. Interface criada no **Stitch**.
2. Exportação **direta** do Stitch para o **Google AI Studio** (não em zip).
3. No AI Studio: sidebar → criar app → configurações da página → **framework Android** selecionado.
4. Com o framework Android, enviar **este PRD**.
5. Código resultante vai para o **GitHub** de Samuel; compilação do APK e releases por lá (GitHub Actions).
6. Samuel instala o APK no Moto G8 Play e valida os critérios da seção 9.
