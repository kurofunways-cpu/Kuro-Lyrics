# Kuro Lyrics Android — 0.2

Branch android exclusivamente para Android; preservar main e recomeco. 0.1 compilada com sucesso (run 48286438010) e instalada pelo usuário. 0.2 adiciona somente botão Atualizar aplicativo, rede sob demanda, metadados version.json e APK em release android-latest, validação de pacote, versão, assinatura, tamanho e SHA-256; instalador Android via provider privado com grant temporário. Android exige autorização do usuário. Não extrair nem modificar ZIPs. Não acessar YouTube.

A assinatura privada permanente deve ficar em Actions secret KURO_ANDROID_SIGNING (senha + PKCS12 base64 em duas linhas, alias kuro-android), nunca no repositório, e deve ser preservada pelo proprietário. CI sem secret gera debug para teste, não publica APK estável; com secret gera release assinado e publica. Primeira migração do debug pode exigir desinstalação do app, mas não da mídia. A cada nova versão incrementar versionCode. Verificar resultado do CI; teste em dispositivo pendente.

O usuário informou que configurou o secret permanente; nova compilação solicitada para validar a assinatura e publicação. Não considerar comprovado antes do resultado do CI.
