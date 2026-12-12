# Lyner — registro do projeto

Registro de continuidade para quem assumir o desenvolvimento, seja em outra sessão ou com outro agente. Ele separa o que foi **implementado**, **compilado/testado no CI** e **validado em dispositivo**.

## Estado atual: Global 1.0 + DEV 1.0-beta3 (branch `beta2`)

### Rodada 3 (dezembro de 2026)

- Versões: Global `1.0` (sem sufixo) e DEV `1.0-beta3`, `versionCode` 47. O sufixo de beta agora vale só para o flavor `dev`.
- Replay abre sempre na visão geral (antes, ao tocar no card da Biblioteca, abria a página de detalhe de "Minutos").
- Stories do Replay de ponta a ponta: o fundo cobre a tela inteira e o conteúdo continua no quadro 9:16.
- Souls aparece acima do Party nas configurações, com descrição e ícone de coração.
- Central de atualizações refeita no mesmo vidro do diálogo de download.
- Botão padrão do Discord: "Visite o Lyner", apontando para https://lyner.pages.dev (o usuário pode trocar o texto).
- Souls: stories na ordem porcentagem → artista → música → playlist. A playlist tem até 50 faixas, com as em comum variando de 10 (0%) a 40 (100%) e o resto dividido entre os dois. Sempre há um artista e uma música "que mais combinam".
- Backend do Souls na Cloudflare: `site/` (Pages Functions + D1), com a mesma API do Go. A paridade do algoritmo é testada nos dois lados com `site/test/parity.json`.
- Site oficial em `site/public/`, publicado por `.github/workflows/deploy-site.yml`.

### Publicar o site e o Souls (Cloudflare)

1. No painel da Cloudflare, copie o **Account ID** e crie um **API Token** com as permissões de conta *Cloudflare Pages: Edit* e *D1: Edit*.
2. No GitHub, crie os secrets `CLOUDFLARE_API_TOKEN` e `CLOUDFLARE_ACCOUNT_ID`.
3. Rode o workflow **Deploy site and Souls (Cloudflare)** (ou faça push na `main` mexendo em `site/`). Ele testa, cria o banco D1 `lyner-souls`, aplica o schema, cria o projeto Pages `lyner` e publica. No final, mostra o endereço e o resultado do health check.
4. Cadastre o secret `SOULS_SERVER` com o endereço mostrado (ex.: `https://lyner.pages.dev`) e gere uma nova build do app.

Os APKs não ficam na Cloudflare, porque o limite é de 25 MB por arquivo. O botão do site baixa o APK universal da release mais recente do GitHub, que é o mesmo lugar onde o atualizador do app procura.

## Como lançar uma versão Global

1. Suba `versionCode` e o número da versão em `build.gradle.kts` da raiz, e escreva `docs/releases/<versão>.md`.
2. Faça o merge na `main`. O "Android Release APK" gera a Global assinada (uns 15 min).
3. Em Actions → **Publish release** → *Run workflow*, informe a versão. O workflow confere a assinatura, o pacote e a versão, e publica a release. O site e o atualizador do app passam a usá-la.
4. **Antes de divulgar:** instale a versão nova pelo site num celular e, quando o Play Protect perguntar, toque em **enviar para verificação**. Cada versão nova é um arquivo novo e pode pedir a análise de novo. Com a opção "Melhorar detecção de apps nocivos" ligada (Play Store → perfil → Play Protect → Configurações), o envio é automático.
5. Se o Play Protect bloquear a instalação, abra uma contestação pelo formulário de apelação do Play Protect.

Pendente: registrar o Lyner no **Android Developer Console** (distribuição completa, US$ 25, com verificação de identidade). Use o pacote `com.lyner.app` e a chave `lyner-release.jks` (SHA-256 `74:02:E2:FB:B8:36:64:75:94:F7:95:48:9C:24:62:2B:11:D4:CC:55:69:CD:42:4B:E1:84:C3:19:A7:6F:83:9C`). O registro pede um desafio assinado com a chave privada. A verificação de desenvolvedor já vale no Brasil desde 30/09/2026 nas lojas participantes, e passa a valer no mundo todo em 2027.

## Histórico: 1.0-beta2 DEV

- Base: `feature/souls` (`179f203`, Beta 1), que por sua vez parte da `main` (`ec19257`).
- Versão: `1.0` + sufixo `beta2`, `versionCode` 46 (em `build.gradle.kts` da raiz).
- Pacotes: DEV `com.lyner.app.dev` e Global `com.lyner.app`, que podem ficar instalados lado a lado.
- PR de rascunho: #2 (`beta2` → `feature/souls`). Não foi feito merge.

### Implementado na Beta 2

| Área | O que mudou | Arquivos principais |
|---|---|---|
| Souls | Servidor automático (`BuildConfig.SOULS_SERVER`), verificação de saúde, estados de erro específicos, consentimento em uma etapa própria, convites aceitos só para o servidor configurado, lista de conexões com nomes, conflito 409 resolvível e textos em resources | `data/souls/SoulsSupport.kt`, `data/souls/SoulsClient.kt`, `ui/screens/SoulsScreen.kt` |
| Souls DEV | Seção "Avançado (DEV)" para apontar para um servidor de testes (só no flavor `dev`) | `SoulsScreen.kt` (`DevServerPanel`) |
| Replay | Minutos tocados a partir de playlists Souls (já fazem parte do total e nunca são somados de novo), música mais ouvida no Souls e conexões concluídas no período, sem dados da outra pessoa | `data/stats/*`, `ui/replay/ReplayScreen.kt` |
| Tela inicial | Botão de atualizações (com indicador) e botão do Party (com indicador de sessão) à esquerda da foto de perfil | `MainActivity.kt` |
| Atualizações | Central com versão instalada, canal, verificação manual e changelog. Canais separados: DEV usa assets `LynerDev-*` e aceita pré-releases; Global usa `Lyner-*` e só a última versão estável. Betas comparadas pelo número | `data/AppUpdateChecker.kt`, `ui/components/UpdateCenterDialog.kt` |
| Google Drive | Mensagem clara para `UNREGISTERED_ON_API_CONSOLE`; no DEV, mostra o pacote e o SHA-1 que precisam ser registrados | `data/backup/DriveErrors.kt` |
| CI | `SOULS_SERVER` repassado ao `local.properties` em `check.yml` e `android.yml` | `.github/workflows/` |

O servidor do Party (endereço, portas, rotas, deploy) **não foi alterado**.

## Configurações externas necessárias (dependem do responsável)

### 1. Google Drive: causa do `UNREGISTERED_ON_API_CONSOLE`

O código usa o `AuthorizationClient` do Google Play services com o escopo `drive.appdata`, e está correto. O erro acontece porque o Google não encontra nenhum cliente OAuth Android para o par **pacote + SHA-1 do certificado**.

Constatado nos APKs do CI:

- **Global** (`com.lyner.app`): assinado com `lyner-release.jks`.
  SHA-1 `70:6E:32:F8:45:F7:43:13:81:17:A9:74:5B:3B:FB:78:63:EF:77:91`
- **DEV** (`com.lyner.app.dev`): **cada build sai com um certificado diferente**, porque o secret `DEBUG_KEYSTORE_BASE64` não está configurado e o AGP gera uma chave descartável a cada execução. Com isso, (a) o Drive nunca funciona no DEV e (b) um DEV novo não instala por cima do anterior.

O que fazer:

1. Cadastrar o secret `DEBUG_KEYSTORE_BASE64` com a chave DEV estável que foi gerada (fica fora do repositório).
   SHA-1 dessa chave DEV: `6C:82:2E:BF:A1:F5:27:FC:71:A5:8B:E3:CD:99:84:FA:3D:4D:32:83`
2. No Google Cloud Console (projeto do Lyner):
   - Ativar a **Google Drive API**.
   - Na **tela de consentimento OAuth**, incluir o escopo `.../auth/drive.appdata`. Em modo de teste, adicionar as contas de teste.
   - Criar **dois clientes OAuth do tipo Android**:
     - `com.lyner.app` com o SHA-1 Global acima;
     - `com.lyner.app.dev` com o SHA-1 DEV acima.
   - Não é preciso `google-services.json` nem client ID no código: o Play services identifica o app pelo pacote + SHA-1.
3. Para confirmar o SHA-1 de um APK: `apksigner verify --print-certs app.apk`. No DEV, a própria mensagem de erro do Drive mostra o SHA-1 em uso.

### 2. Souls: hospedagem HTTPS

Ainda **não existe** um servidor Souls público. Sem ele, o app mostra "O Souls ainda não está disponível nesta versão" e não envia dados a lugar nenhum. Para ativar:

1. Hospedar `backend/cmd/souls` em uma máquina autorizada, seguindo `backend/souls/README.md` (systemd + Caddy com TLS). Use um host **separado** do Party.
2. Confirmar que `https://<host>/api/souls/health` responde `{"ok":true}`.
3. Cadastrar o secret `SOULS_SERVER` = `https://<host>` (somente a origem, sem caminho). O build falha se o valor não for uma origem HTTPS válida.
4. Gerar uma nova build. O app passa a usar o servidor automaticamente.

## Pendências

- Traduções dos textos novos: inglês, português e espanhol estão prontos; os outros 17 idiomas usam o inglês como fallback.
- Testes do Souls entre dois dispositivos reais (depende do item 2).
- Teste do Drive em dispositivo após os registros do item 1.
- Integrar o Souls às stories do Replay anual (`ui/replay/year/`). Hoje ele aparece na visão geral mensal e anual do Replay.
- Antes do lançamento global: backups, retenção e monitoramento do backend Souls, que hoje é um protótipo de instância única.
- Publicar releases no GitHub com assets `Lyner-v<versão>*.apk` (Global) e `LynerDev-v<versão>*.apk` (DEV) para o atualizador funcionar. Hoje não há nenhuma release publicada.

## Roteiro de testes manuais (Beta 2)

**Instalação:** a Beta 1 DEV foi assinada com uma chave descartável. Por isso, a Beta 2 DEV **não instala por cima dela**: é preciso desinstalar a Beta 1 DEV uma vez. A partir daí, depois que `DEBUG_KEYSTORE_BASE64` estiver configurado, as próximas builds DEV atualizam normalmente.

- **Tela inicial:** os botões de atualizações e Party aparecem à esquerda da foto. O Party abre a tela do Party e o indicador acende durante uma sessão. A foto continua abrindo a conta e as configurações.
- **Atualizações:** abrir a central, conferir a versão `1.0-beta2` e o canal DEV, tocar em "Verificar agora" (sem release publicada, deve aparecer "Você já tem a versão mais recente"), e testar sem internet (deve aparecer a mensagem de falha).
- **Souls sem servidor:** deve aparecer o aviso de indisponível, sem campo de servidor, e "Criar meu Souls" fica desabilitado. Um link colado só é avaliado depois de tocar em "Abrir convite".
- **Souls com servidor** (após o item 2): criar, compartilhar, aceitar em outro aparelho, ver os stories, reproduzir, editar nos dois ao mesmo tempo (deve aparecer o diálogo de conflito), testar convite expirado e já usado, excluir e conferir o Replay.
- **Drive:** antes dos registros, deve aparecer a mensagem nova (no DEV, com o SHA-1). Depois dos registros: conectar, cancelar, reconectar, fazer backup, restaurar e conferir o Replay.
- **Regressão:** player, letras, AutoMix, crossfade, busca, biblioteca, Party e Replay mensal; o Replay anual continua bloqueado em 2026.
