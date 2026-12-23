# Kuro Lyrics 0.28 • Android e Windows

Um projeto para os dois dispositivos. A edição anterior do Windows 3.33 é independente.

- **Android** • Abra **Atualizar aplicativo** ou baixe o [APK assinado](https://github.com/kurofunways-cpu/Kuro-Lyrics/releases/download/android-latest/Kuro-Lyrics-Android.apk).
- **Windows 10 ou 11 x64** • [Baixe o ZIP](https://github.com/kurofunways-cpu/Kuro-Lyrics/releases/download/android-latest/Kuro-Lyrics-Windows.zip), extraia a pasta inteira e abra **Kuro Lyrics.exe**. Java e Python acompanham o pacote. A primeira leitura de mídia baixa o FFmpeg verificado (31 MB). Consulte o [guia de uso](desktop/LEIA-ME.txt).

Importe uma faixa autorizada ou um arquivo local, escolha a pasta com os ZIPs e marque os versos. O editor usa as mesmas regras de tempos, pausas, LRC, escolha de letra, análise por categoria e planejamento de cenas. A análise opcional usa os mesmos modelos. A montagem aproveita as fotos e os vídeos que couberem na duração. O MP4 usa H.264, AAC e letra incorporada. A disponibilidade de áudio online depende da fonte.

No Windows, a prévia de áudio no editor aceita até 30 minutos. O player online usa uma aba do navegador. O Windows usa FFmpeg e o Android usa Media3, portanto o visual e os formatos aceitos podem variar. Os rascunhos ficam em cada aparelho. O botão de atualização do PC verifica o novo ZIP e abre a pasta para extração. O executável Windows não tem certificado Authenticode.

## Desenvolvimento

A branch android é a linha de desenvolvimento compartilhada. Altere versionCode em app/build.gradle uma vez. desktop/build.py compila as classes comuns diretamente de app/src/main/java e empacota app/src/main/python/audio_import.py. Para compilar o PC use Windows x64, Temurin 21, Python 3.11, CMake e Visual Studio C++. Gere scene_labels.json e action_model.json conforme o fluxo .github/workflows/android.yml e execute `python desktop/build.py` na raiz. O CI valida testes comuns, APK, MP4 real com dois ZIPs, interface e inicialização do pacote Windows. Só publica após validar versão e SHA-256 de ambos os pacotes e assinatura Android. Os arquivos mantêm o endereço android-latest para compatibilidade.

## Histórico Android

Seleção de pasta e busca recursiva de ZIPs, contador e atualização da lista. Android 7.0+. Novo botão **Atualizar aplicativo**: consulta versão pública do GitHub, baixa APK mais recente para cache privado, verifica SHA-256, tamanho, pacote, versão e assinatura instalada e abre instalador do Android. A instalação precisa de autorização do usuário. Internet apenas para atualização sob demanda.

## Visual 0.3
Tema cinematográfico escuro com detalhes vermelhos, banner original desenhado localmente, cartões ZIP e miniaturas decorativas (não são capas oficiais). Sem leitura de conteúdo dos ZIPs, sem downloads de capas. Atualizador e seleção de pasta preservados.

## Assinatura permanente (uma única vez)
O proprietário deve criar o secret de Actions KURO_ANDROID_SIGNING com duas linhas: senha da chave e PKCS12 em base64 (alias kuro-android, mesma senha de chave e arquivo). Nunca publicar a chave no código, issues ou logs. Guardar cópia privada. Sem secret, CI cria somente artefato debug, não publica a atualização estável. Após configurar, iniciar nova compilação por push na branch android. A primeira instalação assinada pode exigir desinstalar o debug 0.1; não apagar ZIPs originais. Futuras versões devem incrementar versionCode e usar a mesma chave.

APK estável: https://github.com/kurofunways-cpu/Kuro-Lyrics/releases/download/android-latest/Kuro-Lyrics-Android.apk
Actions: https://github.com/kurofunways-cpu/Kuro-Lyrics/actions?query=branch%3Aandroid

Compilação: JDK 17, Gradle 8.13, AGP 8.13.2, Android SDK 36. Windows permanece independente.

## Miniaturas 0.4
Prévia local: usa uma imagem ou quadro de vídeo de uma entrada do ZIP, carregada em segundo plano quando o cartão aparece. Cópia temporária privada de até 32 MiB por entrada, limite total de 96 MiB e 128 entradas por tentativa; arquivo temporário removido após leitura. Não modifica ZIPs nem usa internet para capas. Se não conseguir ler uma mídia compatível dentro dos limites, mantém a miniatura decorativa.

## Miniaturas 0.5
Acesso aleatório ao ZIP quando o provedor permite, amostras distribuídas entre os clipes, até quatro quadros por vídeo, filtro de quadros pretos/uniformes. Limites: 96 MiB por entrada, 256 MiB lidos por tentativa, até 12 mídias. Fallback sequencial limitado para provedores sem acesso aleatório. Cartões com miniaturas horizontais e status de carregamento/falha. Sem alteração dos arquivos originais.

## Miniaturas 0.6
Mais candidatos, limite por mídia 128 MiB e total 384 MiB por estratégia de leitura. Se o provedor impedir acesso direto e a leitura sequencial falhar, tenta indexar uma cópia temporária do ZIP comprimido (até 1 GiB, com verificação de espaço), removida ao terminar. Motivo da falha exibido no cartão. Não modifica originais. A cópia não é descompactação integral.

## Visual 0.7
Banner mostra a primeira prévia disponível da biblioteca, substituída pela primeira com rosto detectado quando disponível; degradê mantém o título legível. Miniaturas procuram rostos com detector nativo offline Android (não identifica pessoas). Tenta outras posições de vídeo e até cinco prévias válidas adicionais, respeitando os limites anteriores. Se não detectar rosto, preserva a primeira cena válida; detecção pode falhar em desenhos de anime. Sem rede adicional.

## Análise experimental de cenas 0.8
Botão Analisar ZIPs, seleção de um arquivo, download inicial explícito (~89 MB) de CLIP ViT-B/32 quantizado (MIT; Xenova/clip-vit-base-patch32, revisão fixa e SHA-256 validado). Inferência offline com ONNX Runtime. CI calcula embeddings de 19 categorias e testa os encoders. Até 1000 mídias por execução, três pontos por vídeo, imagens individuais, máximo 128 MiB por mídia, 8 GiB de leitura e fallback temporário de ZIP comprimido até 2 GiB. Categorias são sugestões visuais, não reconhecimento temporal confiável. Índice e JPEGs privados por ZIP, filtráveis; análise novamente substitui o índice. Não altera ZIPs. Praia/piscina em contexto não sexual. Miniaturas do painel principal permanecem inalteradas. Modelo CLIP: https://github.com/openai/CLIP (MIT); ONNX: https://huggingface.co/Xenova/clip-vit-base-patch32.

## Reprodução 0.9
Toque numa cena analisada para abrir o clipe original no player interno, começando no instante indexado. Controles de reprodução/pausa, início e barra de busca. Imagens abrem em tela própria. Usa cópia privada temporária de uma entrada (até 128 MiB), verificação de tamanho e CRC, e fallback de ZIP comprimido até 2 GiB se necessário. Remove cópias ao sair normalmente; nenhum ZIP original alterado. Suporte a codecs depende do Android. Índices existentes da 0.8 continuam compatíveis.

## 0.10
CLIP B/16 quantizado (novo download ~88 MB), até oito quadros, categorias adicionais, até três rótulos por quadro, incerteza explícita. Não há validação de precisão em animes reais. Exclusão direta no player: autorizar novamente a pasta com escrita, reconstruir ZIP sem a entrada selecionada, verificar CRC de todas as demais, gravar e verificar substituto antes de renomear original para backup; remove backup após sucesso. Provedores sem criação/renomeação/exclusão não suportam edição. Exige espaço livre e ZIP até 2 GiB para cópia original; ZIP reconstruído pode crescer por usar STORED. Em falha de restauração, backup .bak fica na pasta para recuperação manual. Sem lixeira de uma hora nesta versão. Índice remove todas as linhas do clipe após sucesso.

## 0.11 — IA de anime
WD ConvNext Tagger v3 (SmilingWolf, Apache-2.0, revisão 7c4015e3bfa5e29dcee87ba0e7897d1e7604922d, SHA-256 1b8a7abf13d9b8368267df47501d523789c4aeae66b2296ad98483239dfa32eb), download inicial de cerca de 395 MB. Análise offline de imagens de anime via tags gerais permitidas, mapeadas por limiar independente; não usa rating nem identificação de personagem. Imagem completa com padding branco e BGR NHWC conforme código upstream. Um cartão por clipe com categorias agrupadas, filtros por categoria e melhor instante correspondente. Índices CLIP anteriores são exibidos com aviso; reanálise substitui. Não inferir morte por olhos fechados, sangue por cor vermelha, fantasia por estilo, luta por arma. Até 8 quadros: não é modelo temporal de vídeo; pode perder ações e confundir cenas. Teste CI de inferência e seleção de tags, não valida precisão nem desempenho no aparelho. Modelo: https://huggingface.co/SmilingWolf/wd-convnext-tagger-v3

## 0.12 — análise de vídeo experimental e correções
Mantém WD ConvNext. Modo profundo opcional baixa R3D-18 Kinetics-400 (aprox. 128 MiB), exportado de pesos oficiais torchvision 0.20.1 e validado por paridade ONNX/PyTorch em CI. Hash e tamanho incorporados ao APK; ativo separado em release com nome por digest. Analisa 16 quadros a 15 fps em até duas janelas por clipe, descarta cortes abruptos aproximados e ações sem movimento, só usa classes mapeadas com evidência forte. Não é treinado em anime, não interpreta história, emoção ou vídeo inteiro; ganho real precisa ser medido. Modo normal permanece disponível. Segurar cartão permite corrigir categorias; correções locais têm prioridade e sobrevivem à reanálise, sem retreinar o modelo. Exclusão remove correção correspondente. Requer memória e espaço; nenhuma mídia enviada. Fonte: https://docs.pytorch.org/vision/stable/models/generated/torchvision.models.video.r3d_18.html

## 0.13 — navegação durante análise e edição
Resultados progressivos: nomes aparecem assim que o ZIP é enumerado, miniaturas/categorias atualizam por clipe, cartão pode ser aberto durante a análise. Exclusão sem confirmação retorna imediatamente ao navegador, oculta entrada pendente e entra na fila serial. Durante análise, a escrita aguarda conclusão ou cancelamento para não alterar arquivo aberto pela IA; análise pula entradas pendentes quando possível. Enquanto a fila grava, pode rolar/abrir outros clipes; leitura é brevemente serializada com a troca de nomes do ZIP e URIs atualizadas. Falhas devolvem cartão e exibem erro; backup excepcional é informado. Fila em memória enquanto tela ativa, sem garantia se processo for encerrado; voltar à biblioteca bloqueado apenas enquanto existem exclusões pendentes. Não inicia nova análise durante escrita. Mantém posição de rolagem e filtro nas atualizações. Correções manuais indisponíveis durante análise/edição para evitar perder alterações.

## 0.14 — Player por gestos
Deslize para cima ou baixo na área do vídeo para próximo/anterior; botões equivalentes. Sequência é uma fotografia da lista filtrada ao abrir o player, sem mudanças de ordem durante análise. Próximos clipes começam do início. Exclusão direta solicita a fila existente e avança sem fechar player; se último, volta ao anterior; se vazio, retorna à lista. Não altera regras de gravação do ZIP. Cache do clipe anterior liberado e tarefas antigas canceladas; cada clipe ainda precisa ser preparado, não há pré-carregamento. Sessão em memória; após morte do processo, player individual e retorno à lista. Testes unitários da sequência, gestos e reprodução dependem de validação no aparelho.

## 0.15 — primeira etapa de geração
Botão Gerar vídeo · Letra manual abre editor local: seleção MP4/outro vídeo compatível via SAF, prévia com áudio, pausa/reprodução, barra de busca, ±5 s, texto colado, seleção por toque/verso anterior/próximo, marcação de início que avança, fim/pausa LRC, ajuste ±0,25 s, ouvir trecho, desfazer marcações e prévia de verso ativo. Exportação LRC UTF-8 via seletor Android somente após validar ordem/duração e versos marcados. Último rascunho local salvo ao sair; trocar vídeo preserva versos e limpa tempos anteriores. Baseado em ManualLyrics da versão PC main 3.33. Sem IA de letras, sem geração/renderização MP4, sem upload, sem alterações de ZIP. Testes unitários da lógica de tempos; UI e reprodução no aparelho pendentes.

## 0.16 — editor por etapas
Design 1 escolhido pelo usuário: Vídeo → Letra → Marcação → Salvar. Editor de texto separado, cartões anterior/atual/próximo com verso atual destacado e progresso real; toque no cartão atual abre seleção de verso. Reprodução, ±5 s, marcação e navegação ficam fixas abaixo durante a marcação; ajustes finos, ouvir, desfazer e editar no menu. Mantém vermelho/preto da biblioteca (preferência por mudança de uso, não de cor). Salva LRC validado e rascunho com etapa. Não renderiza MP4; teste visual e de interação no aparelho pendente.

## 0.17 — seleção de mídia sem filtro de extensão
O editor usa ACTION_OPEN_DOCUMENT com MIME */*: permite selecionar qualquer arquivo acessível no seletor, inclusive áudio e mídias com MIME incorreto. Reprodução continua pelo motor nativo Android, sem conversão; formatos/codecs incompatíveis exibem erro. Áudio sem vídeo tem cartão próprio. A troca só confirma a nova origem e limpa tempos antigos depois de preparar uma mídia válida; rejeição preserva o rascunho anterior. Arquivos não multimídia não são reproduzíveis. Teste de dispositivo pendente.

## 0.18 — geração de MP4
Na etapa final, Gerar vídeo MP4 valida todos os tempos e abre renderização local com AndroidX Media3 Transformer 1.8.0. Letra branca centralizada em faixa semitransparente inferior, pausas sem texto, vídeo original e áudio (quando presente), H.264/AAC MP4. Vídeo mantém proporção e limita lado maior a cerca de 1280 px; áudio sozinho usa fundo preto 1280×720 a 30 fps com texto central. Geração em cache privado, progresso/cancelamento e seleção de destino após concluir; não altera a origem. LRC continua opcional. Exportação depende de decodificadores/encoders Android, espaço e memória, manter app aberto; sem montagem automática com clipes ZIP nesta etapa. CI testa lógica de tempos e compila; renderização real no dispositivo ainda não validada.

## 0.19
Intervalo de avanço/retrocesso personalizável de 0,1 a 60 segundos, persistido nas preferências. Toque em Intervalo ou segure um botão de busca. Marcação com cartão do verso atual e lista rolável numerada, tempos marcados e seleção direta, inspirada no mockup 4; mantém as quatro etapas e exportação MP4/LRC. Não inclui forma de onda nesta versão. Teste de aparelho pendente.

## 0.20 — Importar por link (experimental)
Aceita link do Letras e usa artista/título do caminho; reconhece explicitamente o link numérico de exemplo 1470907, demais IDs precisam de título. Busca letra na API LRCLIB; não extrai HTML do Letras. Busca áudio na Jamendo com Client ID próprio, somente correspondência exata, download permitido e CC BY/CC0. Alternativa: URL HTTPS direta de áudio autorizado, download privado limitado a 100 MiB, sem seleção de arquivo local. Não extrai áudio do YouTube ou streaming protegido. Se áudio indisponível, oferece importação explícita somente da letra, nunca substitui por outra música. Direitos de uso da letra e gravação devem ser verificados antes da publicação do MP4. Não há garantia de disponibilidade do exemplo. Teste CI de parser/licença e consulta pública diagnóstica, reprodução no aparelho pendente.

## 0.21
Corrige bloqueio da LRCLIB quando há mais de uma versão: escolhe a variante mais repetida, com desempate por existência de letra sincronizada e ordem da API, sem assumir exatidão. Permite iniciar projeto só com letra e editar antes de fornecer mídia; troca explícita não vincula ao áudio anterior. YouTube incorporado ao Letras não fornece arquivo para MP4; integração de áudio autorizado da 0.20 permanece. Testes de seleção de variantes no CI.

## 0.22 — sincronização online com YouTube
Player oficial IFrame em WebView identificado pelo app ID, sem ocultar controles ou extrair áudio. Link de exemplo do Letras 1470907 associado ao clipe oficial HbIC6c3p3Qo confirmado por pesquisa pública (não foi possível verificar o ID embutido no próprio Letras). Outros links permitem colar URL de vídeo correspondente; busca externa opcional. Letra da LRCLIB, marcação por tempo do player, navegação, pausa, desfazer, intervalo configurável, rascunho por vídeo e exportação LRC. MP4 continua exigindo mídia autorizada local: pode transferir as marcações e conferir a mesma gravação. Requer internet, player pode bloquear reprodução por restrição do vídeo/YouTube/WebView; teste real em aparelho pendente. Sem extração ou gravação de áudio YouTube.

## 0.23 — importação automática sem chave
Campo principal único para link Letras, opções avançadas recolhidas. Procura gravação exata por título/artista no Internet Archive sem credenciais, aceita somente CC0 declarado, arquivo original de título correspondente e resultado inequívoco; download privado limitado a 100 MiB. Jamendo e link direto continuam opcionais. Não garante autenticidade de metadados de terceiros nem disponibilidade de gravações comerciais. Usa sugestão de LRC da LRCLIB quando palavras correspondem, tempos são válidos e duração difere no máximo 1,5 s; recusa empate conflitante. Confira sincronização. Sem mudança de licença do projeto: youtubedl-android GPLv3 não integrado; YouTube permanece player online. Não promete importação do exemplo. Teste de aparelho pendente.

## 0.24 — importação de áudio por link (experimental)
Integra yt-dlp Python 2026.12.06 com Chaquopy 17.2.0, EJS e QuickJS-NG 0.16.2 compilado para Android. Tenta baixar faixa pública de áudio correspondente ao ID YouTube conhecido ou informado, somente para mídias cujo download e reutilização sejam permitidos. Não usa contas, cookies, proxies, DRM ou técnicas para contornar restrições de acesso. Se falhar, busca outras fontes e mantém editor online. Limite de 100 MiB, arquivo privado, validação pelo player, sugestão de tempos, sem mudar licença do projeto. Links Letras desconhecidos ainda podem exigir URL de vídeo. CI testa download de áudio próprio local e consulta apenas metadados do exemplo; não confirma download do exemplo ou execução Android. Pode falhar por bloqueios do serviço ou compatibilidade.

0.24 também permite Baixar e gerar MP4 no editor online, usa as marcações já concluídas sem seleção de arquivo, valida duração e faixa de áudio, preserva rascunho se falhar. Na importação bem-sucedida do mesmo ID recupera marcações completas salvas. Pressionar longamente o botão mantém alternativa de arquivo local.

## 0.25 — fundo do MP4
Selecione a pasta de ZIPs na tela inicial. Ao gerar um MP4 com uma música, escolha um ZIP. O app embaralha até 24 clipes compatíveis, corta as bordas para preencher 1280 × 720, silencia os clipes e repete a sequência pela duração da música. A letra acompanha o áudio. Sem clipes utilizáveis, tenta a prévia fixa do ZIP. Sem pasta ou ZIP acessível, usa uma paisagem ilustrada. Uma origem com vídeo mantém a imagem original.

## 0.26 — montagem com a biblioteca inteira
Na exportação de uma música, a pasta selecionada e as subpastas entram automaticamente. O app considera fotos JPG, PNG e WebP e vídeos compatíveis de todos os ZIPs acessíveis. Cada mídia utilizável aparece antes de repetir quando cabe na duração escolhida. Se houver mais arquivos que segundos, escolha cortes rápidos (mínimo 34 ms por cena, pode causar flashes) ou seleção suave (mínimo 1 s por cena). Se a capacidade for menor que a coleção, entra uma seleção. Arquivos corrompidos, sem suporte, acima de 128 MiB ou sem espaço para cache podem ficar de fora. O resumo mostra o uso efetivo.

Use **Analisar ZIPs** antes de gerar para aproveitar os temas reconhecidos pela IA. A montagem cruza palavras dos versos com categorias e tempos já salvos, respeitando correções manuais. Sem análise, alterna os pacotes. A associação por palavras é aproximada. A trilha da música e o relógio da letra continuam independentes dos cortes. Se a origem já é vídeo, a imagem original é preservada.

## 0.28 — tarefas longas continuam fora da tela
Análise de ZIP, geração e gravação do MP4, importação de música e exclusão de clipe agora rodam com um serviço em primeiro plano, notificação de progresso e CPU mantida ativa. Dá para apagar a tela ou usar outro app enquanto a tarefa roda. O serviço termina junto com a tarefa. Fechar o app pelos recentes ainda cancela a tarefa. Mudar para o tema escuro, dividir a tela ou alterar a fonte não recria mais as telas de análise e geração. Falta de memória em um arquivo pula esse arquivo em vez de descartar o resto. Se o Android encerrar o app no meio de uma tarefa, a próxima abertura informa o motivo registrado pelo sistema (Android 11+). O fabricante ainda pode limitar apps em segundo plano. Sem mudança no Windows.
