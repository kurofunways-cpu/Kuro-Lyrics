# Kuro Lyrics Android — 0.5

Branch android exclusivamente para Android; preservar main e recomeco. 0.1 compilada com sucesso (run 48286438010) e instalada pelo usuário. 0.2 adiciona somente botão Atualizar aplicativo, rede sob demanda, metadados version.json e APK em release android-latest, validação de pacote, versão, assinatura, tamanho e SHA-256; instalador Android via provider privado com grant temporário. Android exige autorização do usuário. Não extrair nem modificar ZIPs. Não acessar YouTube.

A assinatura privada permanente deve ficar em Actions secret KURO_ANDROID_SIGNING (senha + PKCS12 base64 em duas linhas, alias kuro-android), nunca no repositório, e deve ser preservada pelo proprietário. CI sem secret gera debug para teste, não publica APK estável; com secret gera release assinado e publica. Primeira migração do debug pode exigir desinstalação do app, mas não da mídia. A cada nova versão incrementar versionCode. Verificar resultado do CI; teste em dispositivo pendente.

O usuário informou que configurou o secret permanente; nova compilação solicitada para validar a assinatura e publicação. Não considerar comprovado antes do resultado do CI.

0.2: compilação assinada e publicação estável confirmadas no run 48289159130. Usuário mostrou tela 0.2 com dois ZIPs. 0.3: escolha do estilo Anime Cinematográfico; banner de paisagem desenhado via Canvas, fundo quase preto, botões vermelhos arredondados, linha de pasta compacta, cartões com miniaturas decorativas locais e nomes dos ZIPs. Sem capas reais, extração, rede adicional ou alteração no atualizador/assinatura. Versão incrementada para 3. Validação visual em aparelho pendente; conferir execução CI antes de declarar compilado.

## Preferência do usuário para próximas atualizações
- Nas próximas versões Android, acompanhar a execução do GitHub Actions referente ao commit da atualização. Só anunciar que a versão está pronta quando a execução terminar verde (`completed` / `success`), os testes e a compilação tiverem sucesso e a etapa de publicação do APK assinado também tiver sido concluída com sucesso (não apenas ignorada).
- Se houver falha, investigar e corrigir quando possível, sem anunciar uma versão incompleta. Se não for possível confirmar a conclusão na mesma conversa, informar a limitação real; não prometer monitoramento em segundo plano sem uma automação configurada.
- Após confirmar o sucesso, responder em português, de forma curta: “🟢 Versão X pronta! Abra o Kuro Lyrics e aperte Atualizar aplicativo.” Evitar avisos finais prematuros e pedidos de confirmação desnecessários. Não confundir compilação bem-sucedida com teste em aparelho real.

Validação da 0.3: commit funcional `a73fe5e97832929d09a5b9bb36756c9641979a40`, run `48296373358` concluído com sucesso, testes do scanner, compilação assinada e publicação estável confirmados. Teste visual no celular ainda pendente.

0.4: usuário confirmou visual 0.3 e pediu fotos reais. Exceção limitada à regra de não extrair: leitura local de uma entrada de mídia por vez para miniatura, cópia privada temporária limitada e removida; nunca descompactar pacote inteiro ou alterar mídia original. Sem rede, IA ou mudança do atualizador. Miniaturas são imagens ou quadros reais do próprio ZIP, não capas oficiais. Cache em memória limitado, trabalho em background, fallback decorativo se não houver mídia compatível dentro do limite. 0.4 precisa de teste em aparelho.

0.4: CI verde run 48297169903; teste do usuário mostrou Angel's Egg sem miniatura real e Cyberpunk com quadro preto. 0.5: seleção distribuída de clipes via ZipFile sobre descritor SAF quando disponível, fallback sequencial limitado, quatro posições de vídeo, filtro de quadro preto/uniforme, limites 96 MiB por mídia e 256 MiB por tentativa, miniaturas horizontais e status. Teste unitário FrameQuality no CI. Não foi possível confirmar a leitura dos ZIPs reais do usuário sem novo teste em aparelho.
