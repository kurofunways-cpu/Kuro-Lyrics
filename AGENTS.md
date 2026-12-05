# Kuro Lyrics — contexto para continuar o desenvolvimento

Atualizado em 05/12/2026. Versão do aplicativo publicada: **3.7**.
Último commit funcional revisado para este resumo: `0f63993cdbcdd8004629d9adac8dba14dbf47f36`.
O código da branch main é a fonte de verdade; este documento pode ficar desatualizado.

## Objetivo e experiência desejada

Aplicativo Windows para criar vídeos de karaokê para uso pessoal. O fluxo ideal é escolher um MP3/MP4 local autorizado e deixar o programa gerar e, se habilitado, enviar ao YouTube como privado. Respostas ao usuário em português brasileiro, curtas e práticas. Prefira implementar e publicar as alterações solicitadas, em vez de entregar somente instruções de programação. Não altere outras contas/repositórios. Não prometa testes ou resultados que não foram efetivamente realizados.

## Repositório e atualização

- GitHub: https://github.com/kurofunways-cpu/Kuro-Lyrics, branch main.
- `ABRIR_WINDOWS.bat`: cria/usa .venv, chama o atualizador, instala dependências e abre app.py.
- `atualizador.py`: consulta o commit de main, baixa app.py, core.py, requirements.txt e LEIA-ME.txt no mesmo commit, verifica os hashes Git e compila os arquivos Python antes da substituição. Usa .versao-github como marcador. Se a atualização falhar, tenta usar arquivos locais.
- O atualizador instalado não baixa arquivos novos nem atualiza a si próprio. Mantenha mudanças executáveis nos arquivos da lista ou prepare uma migração explícita do inicializador, se necessário.
- Para novas versões, leia os arquivos existentes e o HEAD, preserve funções/configurações, teste e publique os arquivos relacionados no mesmo commit sempre que possível. Atualize o título da janela e o LEIA-ME. Verifique a publicação. O usuário fecha e reabre pelo .bat para receber a atualização.
- Não envie segredos, tokens, arquivos de áudio, vídeos, modelos, preferências pessoais ou fundos privados ao repositório público. Não modifique arquivos do usuário via GitHub.

## Arquitetura

- app.py: interface Tkinter, seleção de arquivo, configurações, autorização, fila de mensagens, tarefa em thread, geração e upload.
- core.py: busca LRCLIB, processamento de LRC, transcrição faster-whisper, alinhamento, legendas ASS, FFmpeg via imageio-ffmpeg, criação de fundos, registro de duplicados e integração YouTube Data API v3.
- requirements.txt: faster-whisper, imageio-ffmpeg, google-api-python-client, google-auth-oauthlib.
- vídeos Full HD 1920x1080, 24 fps, H.264/AAC; cópia local em videos/.
- modelos base/small/medium; medium é a recomendação quando a precisão importa, mas o modelo roda em CPU e pode demorar.
- Entrada MP3/MP4 e formatos similares; links do YouTube ainda não são entrada de áudio. Se oferecer identificação por link no futuro, use métodos autorizados e mantenha a seleção de arquivo local.

## Letras e sincronização

- Se existir um .lrc ao lado do áudio com mesmo nome, usa esse arquivo diretamente.
- A LRCLIB é consultada por artista/título e variações do nome. Limpeza do nome remove sufixos Lyrics e códigos gerados. O serviço pode não conter a música ou conter outra gravação.
- A partir da 1.8 os tempos da LRCLIB não são usados diretamente: Whisper analisa o áudio real, depois align_online_text tenta preservar a escrita online com os tempos reconhecidos.
- Desde 1.9, o alinhamento parcial compara tokens normalizados por SequenceMatcher, aproveita os versos com limites correspondentes e mantém a transcrição nos demais trechos. O log mostra cobertura e versos aproveitados.
- Isso não é alinhamento fonético garantido; canto, instrumentos, repetições, palavras omitidas e gravações diferentes ainda podem causar erros.
- Preferências visuais: várias frases inteiras visíveis, ordem de leitura de cima para baixo, rolagem vertical, verso atual amarelo, próximos versos antecipados; finais de frase isolados devem ser unidos quando houver evidência de continuação. Não alterar a escrita arbitrariamente.
- Contagem regressiva 5→4→3→2→1 nos últimos cinco segundos de pausas detectadas, menor para pausas de 2–4 segundos, sem contagem abaixo de 2 segundos ou depois do último verso. A contagem termina na entrada vocal estimada. Não inventar tempos de pausa quando não houver evidência.
- Caso de regressão: João e Maria (Chico Buarque). Uma correspondência de LRCLIB de outro intérprete/versão teve tempos incompatíveis; depois a busca encontrou quatro letras, mas o alinhamento integral rejeitou todas. O usuário relatou também palavra final “feliz” isolada e contagem dessincronizada. Reproduzir com o arquivo autorizado do usuário quando disponível; não presumir que a 1.9/2.0 resolveu o caso real.

## Fundos inteligentes (2.1)

- Estático, Inteligente (fotos), Inteligente (animação), Inteligente (misto). Preferências anteriores mantidas.
- Feedback do usuário após testar uma música na 2.0: ilustrações pareciam infantis, simples e repetitivas. Prefere estética adulta/cinematográfica, imagens realmente diferentes e trocas mais frequentes.
- Temas por palavras-chave em blocos aproximados de 5 segundos (antes 12). Biblioteca local tem prioridade; evita reutilizar arquivos durante a mesma música.
- Sem mídia local inédita, consulta Wikimedia Commons com termos temáticos genéricos, filtra fotos JPEG horizontais marcadas como domínio público/CC0, sem restrições declaradas. Cache em fundos/.commons_cache; arquivos de fontes .fontes.txt ao lado dos MP4. Não envia a letra/título da música a essa consulta. É necessário conferir direitos antes de publicar; a classificação online não garante todos os direitos.
- Fallback abstrato cinematográfico (texturas, luz, névoa, partículas), não fotos reais. Zoom alternado, transições breves. Sem clipes locais, animação usa movimento de câmera sobre fotos/abstratos, não vídeo novo por IA.
- A disponibilidade de fotos depende do serviço, metadados e conexão. Testar downloads, limites de rede, cache, diversidade das imagens e renderização no Windows. Não houve teste de ponta a ponta da 2.1.

## Modo AMV (2.2)

- Novo modo AMV (anime) no menu. Biblioteca fundos/anime/<tema>/ para mídias autorizadas, incluindo clipes e imagens.
- Cortes aproximados de 3 a 6 s conforme energia/onsets do áudio (RMS de PCM 8kHz); não é detecção precisa de batida.
- Fonte automática: curta Sol Levante, Netflix/Production I.G/Akira Saitoh, encode Alexis Lours, CC BY 4.0. Consulta derivatives da API Commons e baixa transcode VP9 720p/480p limitado a 85 MB; cache fundos/.amv_cache. Seleciona trechos diferentes, não faz reconhecimento semântico do curta. Remove áudio original, mantém letra da música. A partir de 2.2.1, créditos apenas no arquivo .fontes.txt e descrição YouTube, nunca sobrepostos ao vídeo, por preferência do usuário. Salvar atribuição antes de disponibilizar o vídeo para upload. Para envio manual, copiar a atribuição do arquivo local. Fonte https://commons.wikimedia.org/wiki/File:Sol_Levante.webm e licença https://creativecommons.org/licenses/by/4.0/.
- Busca alternativa por artes anime CC0/domínio público, PNG/JPEG/WebP. Se indisponíveis, fallback abstrato. Não gera anime novo por IA nem baixa episódios comerciais.
- Usuário quer aparência adulta, cortes variados, cenas de anime e movimento; manter outros modos.
- Pendente: testar download real da transcodificação Commons, créditos legíveis, renderização e sincronização de cortes no Windows. Não declarar teste completo realizado.

## Perfis de edição AMV (2.3)

- Referências consultadas: A Droga do Amor (Toradora), Cheia de Manias (skidzze), BIBI PHONK BR e tutoriais brasileiros sobre marcação de batidas, cortes e transições. Pesquisa baseada em descrições e metadados; não foi possível assistir aos vídeos quadro a quadro. Não copiar ou baixar os AMVs de referência.
- AMV (anime) escolhe perfil por palavras da letra; AMV (romântico) e AMV (ação) permitem escolha explícita. Em romance, intervalos mais longos (~3–5 s), zoom lento, cores suaves, fades e ajuste a entradas dos versos. Em ação, cortes diretos mais rápidos (~1,3–3 s), contraste moderado e zoom mais rápido, sem flashes intensos.
- Análise de acentos por fluxo espectral e energia RMS; não garante sincronização perfeita à batida. Classifica movimento visual dos trechos de Sol Levante para favorecer cenas calmas ou dinâmicas, sem reconhecimento semântico de casais, batalhas ou personagens. Pastas locais romance e acao permitem seleção temática mais precisa.
- Créditos continuam apenas na descrição e arquivo local. Não foram realizados testes de renderização Windows ou upload desta versão.

## Configurações e dados locais

- videos/.kuro_preferences.json: modelo, idioma, fundo, modo, biblioteca, privacidade, upload, substituição local e última pasta de músicas. Salva alterações automaticamente.
- videos/.replace_youtube: escolha explícita de excluir duplicados remotos; não habilitar por conta própria.
- videos/.kuro_index/: registros de origem/saída, hash de letra, ID do YouTube e data, a partir da versão 1.4.
- client_secret.json, token.json e token_replace.json são privados, permanecem locais. A autorização de teste OAuth pode expirar após sete dias.
- Substituição local compara hashes de origem/saída ou nome + letra normalizados, confere integridade e só apaga arquivos registrados após gerar o novo e, se solicitado, concluir upload.
- Exclusão remota é opcional, requer OAuth adicional, limita-se aos vídeos próprios registrados privados/não listados do mesmo canal, e deve aguardar confirmação de processamento do novo. Nunca apagar vídeos sem registro ou de outro canal. A partir da 2.3.1, públicos somente com autorização específica e substituto público processado. A confirmação de processamento não garante ausência de bloqueio autoral. Se houver erro, preservar anteriores. A remoção no YouTube é definitiva.
- Não apagar ou substituir vídeos do usuário durante tarefas de diagnóstico, testes ou monitoramento; use mocks/arquivos temporários.

## Histórico resumido

1.1: MP4, contorno de incompatibilidade PyAV, atualizador GitHub.
1.2: LRCLIB, rolagem vertical.
1.3: junção de fragmentos, destaque por palavra e pausas.
1.4: limpeza de nomes e duplicados com registro.
1.5: contagem regressiva.
1.6: busca online ampliada, alinhamento de texto.
1.7: preferências persistentes.
1.8: recalcular tempos com áudio real.
1.9: alinhamento parcial e métricas no log.
2.0: quatro modos de fundo inteligente.
2.1: cenas de 5 segundos, fotos online de domínio público/CC0, fallback abstrato e menor repetição.
2.2: modo AMV, clipes autorizados, ritmo aproximado e créditos.
2.2.1: remoção de créditos sobrepostos; atribuição na descrição e arquivo local. Não altera vídeos já renderizados. Pendente teste real no Windows e upload (limite do YouTube atingido anteriormente).

## Testes prioritários e pendências

1. Validar sintaxe de app.py e core.py (`python -m py_compile app.py core.py`) e testes em ambiente temporário. Testar alinhamento com letras sintéticas e timestamps conhecidos; pausas no início, meio e fim; fragmentos curtos, acentos e repetições.
2. Renderizar áudio sintético + LRC com fundo estático e todos os modos inteligentes, com biblioteca vazia e mídias locais; confirmar duração, resolução, legibilidade, sincronização e fallback. Checar filtros FFmpeg no binário Windows empacotado.
3. Testar atualização a partir de uma versão anterior, preservando preferências, tokens, vídeos e fundos.
4. Testar OAuth e duplicados em conta de teste somente com autorização explícita. Não executar exclusões reais em testes automáticos. A confirmação de processamento pode demorar mais que o limite atual; preserve o vídeo anterior se não confirmar.
5. O usuário confirmou geração e upload de vídeos de versões anteriores. Não há confirmação do funcionamento de ponta a ponta da 2.0 no Windows, nem de correção definitiva do caso de sincronização acima. Não declarar esses testes como concluídos.
6. Melhorias futuras, se solicitadas: identificação confiável da gravação pelo áudio, alinhamento fonético robusto, fontes autorizadas de letras/fotos/clipes, desempenho de renderização.

## Como iniciar outro chat

Leia este documento e os arquivos relevantes do repositório conectado. Confirme a versão real na branch main e no log/título do programa. Continue da solicitação atual do usuário; não reinstale ou recrie tudo. Se faltar algum diagnóstico indispensável, peça apenas o log ou exemplo necessário. Ao concluir uma mudança importante, atualize este documento com versão, commit funcional, alterações, testes reais e pendências. Não registre informações pessoais ou credenciais neste documento público.

2.3: perfis AMV automático, romântico e ação; pesquisa de referências brasileiras; análise aproximada de acentos e movimento visual.

## Duplicados públicos (2.3.1)
Feedback: três vídeos duplicados estavam públicos e eram preservados pela regra anterior. Nova opção Incluir vídeos públicos duplicados, desativada inicialmente e com consentimento explícito, salva em videos/.replace_youtube_public. Só permite apagar públicos se o substituto público estiver processado, no mesmo canal e corresponder aos registros locais. O botão Limpar duplicados existentes permite selecionar o MP4 local já enviado que será mantido, sem novo upload. Não apaga por título apenas, não apaga vídeos sem registro. Logs mostram impedimentos. Não foi testada exclusão real nem houve exclusão de vídeos durante a publicação da atualização.

## Importação automática de clipes (2.4)
Usuário baixou ZIPs de clipes agrupados por anime e não quer separar manualmente. Novos botões Importar ZIP de animes (múltiplos arquivos) e Importar pasta de clipes (recursivo). Copia apenas vídeos, preserva originais, valida entradas ZIP, limita tamanho, deduplica SHA-256 e registra duração e intensidade de movimento por FFmpeg/numpy em anime/importados/.kuro_clips.json. A montagem AMV prefere clipes locais importados a fotos e fontes online, alterna animes, evita repetição até esgotar a biblioteca e favorece movimento baixo no romance e alto na ação. Não reconhece semanticamente casais/lutas; classificação aproximada. Importação não publica arquivos; somente mídias autorizadas. Ainda não testado no Windows com ZIPs reais. Próximos testes: importação, duplicados, arquivos corrompidos, seleção por perfil e renderização.

## Playlists YouTube (2.5)
Modos Desativado (padrão), Por gênero (tag genre, sem inferência), Por artista (tag artist ou prefixo do arquivo), Por estilo AMV e Manual (nome, URL, ID ou seleção após Listar). Metadados gravados no registro local. Playlists novas privadas; vídeos não públicos só entram em playlists privadas. Token OAuth separado token_playlist.json com escopo youtube.force-ssl, removido ao desconectar. Valida canal e evita repetir inclusão. Adicionar à playlist permite incluir MP4 local já enviado sem novo upload. Antes de excluir duplicado remoto, copia associações das playlists do próprio canal para o novo vídeo; falhas preservam versões antigas. Não garante posição exata nem playlists de terceiros. Consultada documentação oficial playlists e playlistItems. Não testado com conta real nem no Windows. Nenhuma playlist criada durante a publicação.

## Letras sem IA (2.6) — preferência obrigatória do usuário
Não usar IA para corrigir, completar, transcrever, traduzir ou substituir letras. Whisper e alinhamento híbrido removidos do fluxo e requisitos. Não voltar a ativá-los sem pedido explícito. get_cues usa LRC escolhido, LRC de mesmo nome, letra LRC/SYLT embutida (mutagen), cache por SHA-256 do áudio ou LRCLIB. Consulta /api/get com álbum e duração, seguida de /api/search com variações de título/artista; só aceita letras sincronizadas de identidade compatível e duração até 2 s de diferença. Título/artista opcionais e escolha LRC na interface substituem os controles IA. Sem letra sincronizada confiável, interrompe geração em vez de inventar. Não junta versos automaticamente no ASS. Mantém texto da fonte, embora quebras visuais de linha possam mudar. Dependências novas numpy e mutagen; modelos antigos não são apagados. Limitação: mesma duração não comprova gravação idêntica, LRCLIB pode ter erros ou não possuir a música. Não testado com os arquivos do usuário nem no Windows. Documentação LRCLIB: https://lrclib.net/docs.

## Busca de letras 2.6.1
Caso relatado: Tavin - Namoral Cansei (Prod. Ciro Daniel).mp4. A busca incluía créditos de produção e não reconhecia a grafia Na Moral Cansei. Corrigido: normalização do título antes da limpeza, variantes de grafia, tentativa de crédito colaborador explícito, comparação sem espaços no título, logs de duração/candidatos. Botão Buscar LRC na web abre navegador com busca alternativa; não raspa sites de letras. LyricDown possui uma página LRC para Na Moral Cansei (Tavin), mas a compatibilidade com o arquivo do usuário não foi verificada. LRCLIB API não acessível pela ferramenta de pesquisa; não afirmar que a música foi encontrada nela. Sem IA, preserva a letra e a exigência de sincronização. Teste Windows pendente. Commit funcional: ba67c1cf3330e8138aa18b48f8983f48444fe349.

## Leitura rápida e ajuste de sincronização (2.7)
Usuário relatou avanço de frase antes do fim do canto e dificuldade de ler letras rápidas. Novos modos Automático (heurística de densidade de versos e palavras por segundo, sem IA), Normal e Leitura rápida. ASS sem animação de rolagem; verso anterior imediato branco legível; atual amarelo; próximos versos antecipados (dois no normal, três no rápido); painel translúcido e contornos reforçados no rápido. Se fim explícito da fonte sobrepõe próximo verso, mantém ambos destacados. Sem criar tempos por palavra. Campo Ajuste da letra (s) entre -10 e +10: positivo atrasa, negativo adianta, padrão zero, reinicia por geração. Não altera áudio, LRC, texto ou hashes de origem. Modo leitura persistido. Desvio não constante exige LRC da gravação correta; não afirmar que detecta fim de canto pelo áudio. Commit funcional 3580ad531f5a018a8cad09c6a15481613195b73a; documentação c1c6f3bb56eba6e593ed1f9e1593ab0945e3e570. Não foi possível baixar o código para teste local neste ambiente; renderização Windows e verificação auditiva pendentes.

## Editor de letra manual (2.8)
Usuário pediu opção de colar a letra manualmente. Botão Letra manual seleciona a música e abre editor de texto com importação TXT/LRC, carga da letra encontrada (sem IA), reprodução local, busca por posição e marcação F8 de início de verso e F9 de fim/pausa. Validação de timestamps crescentes e dentro da duração, sem distribuição artificial dos tempos. LRC manual salvo atomicamente em letras/manuais/<SHA-256 do áudio>.lrc, priorizado em get_cues salvo LRC explícito. Salvar e gerar reutiliza a música escolhida e respeita as preferências de upload/visibilidade existentes. pygame>=2.6.1,<3 para prévia OGG temporária via FFmpeg. Não altera palavras automaticamente. Dependência e reprodução Windows ainda não testadas; sincronização é manual e sujeita à precisão da marcação. Commit funcional 025cd1f2400dbe01e51e2e707c8a53ebd4060838.

## Campo de letra na tela principal (2.8.1)
Usuário prefere colar a letra diretamente no HUD, sem abrir editor. Campo ao lado do log, opcional, aceita texto simples ou LRC. Texto simples usa comparação determinística difflib e programação dinâmica limitada para reaproveitar tempos existentes: similaridade global >=85%, grupos locais >=67%, permite agrupamento de até quatro versos adjacentes sem atravessar pausas explícitas maiores que 0,5 s. Preserva palavras fornecidas e não inventa tempos nem usa IA. Em incompatibilidade, mantém texto e interrompe geração; editor manual recebe texto colado. Em sucesso salva LRC manual por hash e limpa campo. Não comprova correspondência acústica, nem garante alinhamento perfeito. Commit funcional e932e4da1d0823907c2d6ac91debd321e690285f. Sem testes no Windows ou com o LRC real do usuário.

## Revisão de sincronização (2.8.2)
Usuário relatou que destaque passa ao verso seguinte antes de terminar o canto. Em vídeo anexado de 21,43 s, quadros mostram troca do verso longo sobre o tempo da maldade para Agora era fatal; não foi possível confirmar o instante acústico de término do canto. Adicionado botão Revisar tempos: usa tempos da última geração da sessão, inclusive deslocamento global; editor colore verso ativo durante reprodução, permite ouvir desde 3 s antes da linha e alterar um timestamp por vez em passos -0,25/+0,25/+0,50 s, sem ultrapassar vizinhos. Salva por hash e permite gerar novamente. Editor também tenta carregar cache LRCLIB existente. Sem IA, não detecta automaticamente o fim do canto. Alteração não corrige LRC automaticamente; exige conferência auditiva. Commit funcional 99f6fc0566bec037c31f9d1075d948c577b6c76e. Teste Windows e prévia de áudio pendentes.

## Validação LRC (2.8.3)
Caso relatado: O Sol e a Lua — Pequeno Cidadão, arquivo 227,6 s; candidato LRCLIB 228 s rejeitado apesar da diferença de 0,4 s, outros 230 s. O código anterior também rejeitava qualquer início de verso após a duração. Não foi possível confirmar o conteúdo exato do LRC rejeitado. Nova validação ignora somente marcadores finais explícitos (notas musicais, fim/outro/instrumental entre parênteses/colchetes), limita fins à duração real, rejeita versos reais fora do áudio ou tempos coincidentes. Prefere até 2 s; fallback até 3 s com aviso de revisão. Diagnóstico ordena candidatos pela duração e informa motivo. Sem IA e sem inventar início de verso. Commit funcional ad67c35198b691d5269f18199c2ccb3383c7a2d8. Não testado com a gravação ou LRCLIB real.

## Acesso rápido a vídeos (2.8.4)
Usuário relatou sumiço dos botões de abrir pasta e publicar. Código ainda os continha na parte inferior, possivelmente cortada pela altura da janela. Barra movida para logo abaixo de Escolher música e gerar. Novo botão Publicar vídeo salvo permite escolher MP4 concluído em videos/ com registro local, checa hash e ausência de ID de envio, confirma visibilidade e utiliza finish_video sem renderizar nem substituir cópias locais. Substituição remota segue consentimento existente. Sem teste visual Windows ou upload real. Commit funcional b15ac94fe7157deb81bd633704aab82124bbf599.

## Rotação persistente de clipes (2.8.5)
Usuário possui cerca de 20 GB ou mais de clipes e relatou repetição entre gerações. Causa: escolha anterior ordenada por movimento/nome e limitada ao grupo de topo, com histórico reiniciado por render. Agora imported_anime_pool inclui arquivos válidos nas subpastas da raiz anime além do índice. Seleção ponderada aleatória entre clipes menos usados (histórico .kuro_usage.json por caminho relativo, salvo atomicamente após concatenação); preferência de movimento/tema/duração e anime diferente sem excluir permanentemente outras mídias. Evita repetir na mesma montagem até esgotar clipes disponíveis. Até três alternativas locais após falha de decodificação. Log de total, inéditos e distintos usados. Sem necessidade de reimportar. Histórico começa nesta versão; clipes não indexados têm movimento/duração desconhecidos. Teste isolado da função de seleção com 500 clipes simulados e cinco músicas de 100 cenas, sem repetições; não testada renderização Windows nem biblioteca real. Commit funcional 536394ab9ed7894d1c32a69da52c7453b37632f0.

## Covers dublados e ausência de LRC (2.8.6)
Usuário relatou falha com INSANE (A Hazbin Hotel Song) DUBLADO PTBR - Black Gryph0n & Baasik (Fansing_Cover).mp4, duração 180,3 s, com e sem texto colado. Pesquisa externa identificou a versão Fandub Xtreme (https://www.youtube.com/watch?v=uVqDZ48HbxE e https://www.cifraclub.com.br/fandub-xtreme/insane-a-hazbin-hotel-song-versao-em-portugues/letra/), sem confirmar LRC. Alias específico de busca para esse nome, preserva marcadores de dublagem e evita versão original quando não identificada a versão (exceto escolha manual explícita). LyricsNeedTiming diferencia falta de tempos de falha de render; a UI abre ManualLyrics com áudio selecionado e texto colado, sem traceback, e suprime evento done prematuro. Cancelar mantém texto e restaura campos de busca. Não há IA nem tempos inventados. Commit funcional 6473fdbbd4caee4334a08c22e7958b370433558d. Sem teste real de LRCLIB, áudio ou interface Windows.

## Sincronização automática opcional (2.9)
ATUALIZAÇÃO DE PREFERÊNCIA: usuário autorizou explicitamente IA exclusivamente para determinar os tempos da letra fornecida. Continua proibido gerar, corrigir, substituir ou completar a letra com IA. A busca LRC normal continua sem IA. Botão Sincronizar com IA (só tempos) abre áudio escolhido e editor, e dispara análise se houver texto. Editor também oferece Sincronizar automaticamente (IA), idioma Português padrão/Automático/Inglês/Espanhol. core.align_lyrics_local instala faster-whisper>=1.1,<2 sob demanda no Python atual (não depende do marcador installed.ok), baixa modelo small para modelos/whisper, CPU int8, extrai WAV temporário 16kHz mono via FFmpeg, reconhece palavras com timestamps localmente, não salva nem publica transcrição. match_audio_word_times normaliza somente para comparação SequenceMatcher monótona, exige correspondência das palavras inicial/final e >=75% dos tokens do verso, filtra baixa confiança, intervalos anormais e tempos coincidentes. Retém o texto original (exceto espaços externos, linhas vazias e marcas LRC antigas); devolve linhas sem tempos quando incertas, exige completar antes de salvar. Método de associação por reconhecimento, não forced alignment fonético. Pode errar no canto/refrões. UI bloqueia alterações durante tarefa, exibe contagem e revisão antes de salvar. Teste isolado em Python da função copiada: cinco exemplos (acentos/pontuação, verso ausente, ausência de correspondência, palavra interna diferente, refrão repetido) passaram, palavras fornecidas preservadas. Tentativa de baixar código publicado para compilar falhou por DNS; compilação integral, modelo e Windows não testados. Commit funcional ef1faef74f21b92d759710c928f5f8456f879dd0. Não declarar teste de áudio real nem prometer sincronização perfeita.

## Compatibilidade do sincronizador (2.9.1–2.9.2)
2.9.1 adicionou lock por processo, cache em memória do reconhecimento por hash/idioma/modelo e contador de tempo no editor. Usuário confirmou mensagem de erro open() got an unexpected keyword argument 'metadata_errors' em 2.9.1. Problema conhecido do Faster Whisper com PyAV 19 (SYSTRAN/faster-whisper issue #1589). Em 2.9.2, usa wave e NumPy para ler WAV PCM mono signed 16-bit little-endian 16kHz criado pelo FFmpeg, normaliza para float32 e passa ndarray diretamente a model.transcribe, evitando decode_audio/av.open. Mantém modelo Small existente e preservação do texto. Commit funcional 52667274f2ac9132c764c7e69c14566e1e17a859. Teste real no Windows pendente.

## Letra protegida e sincronização integrada (3.0)
Usuário esclareceu que a proibição de IA era sobre alterar a letra, não analisar áudio. Integra a opção persistente IA nos tempos ao gerar (default true), e seleção Base/Small/Medium (small padrão). Texto colado sem tempos segue diretamente ao editor automático, sem depender de LRCLIB. Sem texto, get_cues(allow_plain=True) permite letra simples LRCLIB apenas com identidade forte, duração até 3s e sem conflito de texto entre candidatos mais próximos, via LyricsNeedTiming.text. Letras online sincronizadas entram no editor para análise do áudio; LRC local explícito, LRC de mesmo nome e manual já salvo continuam prioritários e não são reanalisados automaticamente. Preserva ajustes de busca/delay no cancelamento; confirma salvamento antes de renderizar, sem loop de realinhamento. Matcher faz segunda passagem fuzzy limitada entre âncoras reconhecidas, com similaridade de palavras iniciais/finais, limiares e rejeição de candidatos temporalmente ambíguos; mantém linhas incertas sem tempo, não interpola nem usa transcrição como texto. Modelos locais CPU int8; cache da última análise inclui modelo. Não é forced alignment fonético. Commit funcional 0cdbc69c879420c611d1df6a7367113665d17972. Conferência estática do fluxo; download do código para compilar falhou por DNS, sem teste integral, modelo real ou Windows. Não declarar testes não realizados.

## Créditos no YouTube (3.1)
Usuário solicitou créditos automáticos na publicação. render_video gera .fontes.txt completo para cada render, com metadados disponíveis (título/artista/compositor/letrista/álbum/copyright), campos explícitos de busca quando fornecidos, nome de arquivo rotulado como não verificado quando faltam título/artista, origem da letra por source_info e revisão inicial, créditos Commons com artista/licença/URL, Sol Levante CC BY 4.0, grupos de clipes locais efetivamente usados rotulados como não verificados, e créditos adicionais fornecidos no botão Créditos... por vídeo. upload_description usa o sidecar também para publicação posterior, com fallback para título e créditos visuais legados. Não inventa titulares, não altera publicações existentes, rejeita descrições >5.000 bytes sem truncar atribuições. Crédito não substitui autorização. Commit funcional 137cf00bf399303d55230bdfcf8a3ad404d736f2. Sem teste integral no Windows ou envio real ao YouTube. Fonte original de letras manuais previamente salvas pode ser desconhecida.

## Sincronização por trechos (3.2)
Relato real: INSANE cover PTBR 180,3 s; Small marcou 26/44, Medium 34/44, duas linhas restantes eram separadores decorativos sem texto cantado. alignment_lines exclui linhas sem tokens. complete_pending_times preserva marcas válidas existentes, agrupa versos sem tempo entre marcas anteriores/seguintes, analisa janelas PCM de até 45 s, até 14 tentativas por operação, utiliza matcher com tempos absolutos e aceita apenas marcas ordenadas dentro da janela, sem interpolação. Segunda passagem após análise inicial parcial; botão Completar pendentes no editor permite reanalisar apenas faltantes, inclusive com texto parcialmente sincronizado colado e outro modelo. Não garante encontrar todos os versos, nem acerto acústico. Sem teste real de áudio ou interface Windows nesta versão. Commit funcional bb14c633974959ee884c3a2c6abf4c471bc82244.

## Modelo Large-v3 (3.3)
Usuário afirmou que o PC aguenta modelos pesados e pediu priorizar qualidade. Whisper Large-v3 completo escolhido como padrão (não Turbo), confirmado suporte no Faster Whisper upstream. core.ALIGN_MODELS e DEFAULT_ALIGN_MODEL centralizam opções Base/Small/Medium/Large-v3-turbo/Large-v3. Migração única via align_model_revision=1 para substituir padrão antigo; escolhas posteriores persistem. Mantém CPU int8, cache por modelo, PCM local, segunda passagem nos pendentes e texto protegido. Primeiro uso baixa novos pesos (~3 GB). Não adiciona separação de vocais nem alinhamento fonético nesta versão. Ganho real em canto não verificado; sem teste integral no Windows. Commit funcional 87189968949c11614835de8c6ca93746335ec038.

## Metadados do YouTube (3.4)
Usuário quer títulos/descrições naturais e tags nos vídeos publicados. Não há acesso direto ao canal pela conversa; implementação local usa playlist_service (OAuth youtube.force-ssl), lista uploads da conta, gera sugestões determinísticas apenas para lyric videos identificáveis, preserva créditos/avisos e tags existentes, troca sufixo Lyrics por (Letra), introdução genérica conhecida por texto referente à música. Editor revisa campos e seleção antes de aplicar. update_channel_metadata verifica propriedade e mudanças desde leitura, valida limites, salva backup .metadata_backups, envia somente snippet com categoria e idiomas existentes. Não reenvia, apaga nem altera visibilidade. Documentação API videos.update consultada. Não testado com conta real ou Windows. Commit funcional f0a05a9b902f9962614e9e6e377e5374f4dbe719.

## Contagem regressiva completa (3.5)
Usuário quer contagem desde o fim real do canto, inclusive palavra prolongada, até o verso seguinte, sem limite de 5 s; não mostrar pausas menores que 1 s. countdown_intervals passa a gerar todos os segundos da pausa conhecida, quantização em centésimos ASS; write_ass mostra Próximo verso em N s no topo e evita contagem durante outros versos com fim explícito sobreposto. Apenas fins conhecidos (estimados pela IA ou marcas de pausa), sem inventar fim para LRC com início apenas. complete_pending_times conserva novas marcas de fim válidas, além de inícios. Editor mostra contagem na prévia, F9 e ajustes permitem revisar fins. Teste isolado da função de contagem: 3/15/40/1800 s, fracionário, 1 s, pausa <1 s, intervalo invertido e NaN passaram. Não testado render integral ou Windows; reconhecimento vocal pode errar fim de nota sustentada. Commit funcional 62cf5a21c87b4a06ca4fcfc8ccf06f519b53ae1c.

## Sugestões ampliadas (3.6)
Screenshot real mostra Tavin - Namoral Cansei sem sugestões porque não tinha sufixo Lyrics nem introdução padrão. suggest_video_metadata agora reconhece categoriaId 10, uploads registrados no INDEX e opção force_lyric. Categoria Música sem confirmação de lyric video recebe descrição/tags sem afirmar ser lyric video. Editor oferece Gerar como letra e Gerar todos como letra (confirmação local), marca sugestões para revisão; preserva descrição pessoal, créditos, avisos, tags; acrescenta identificação pelo título (não comprova autoria). Novos uploads recebem sugestões de título/descrição/tags automaticamente. Sem identificação externa de autores, sem IA generativa, sem teste real Windows ou YouTube. Commit funcional 09352d6c3bd7913f2f3cbd691d26bbe32bef7a71.

## Descrições naturais (3.7)
Usuário rejeitou descrição repetitiva de Tavin - Namoral Cansei, quer comentário pessoal, música, hashtags, créditos sem tom burocrático. natural_video_description retira introduções automáticas conhecidas e identificação redundante, preserva comentários pessoais literalmente (não corrige nem inventa opiniões/risadas), mantém créditos e avisos conhecidos, gera hashtags do título e #Letra quando aplicável. suggest_video_metadata usa a função tanto no editor de publicados quanto em novos uploads. Não altera diretamente o canal, não identifica autores externos, sem teste integral Windows/YouTube. Commit funcional a4c0df14ed7520b5017b86a8d88460216fe678eb.

## Créditos simplificados (3.8)
Usuário mostrou descrição real de INSANE cover PTBR com título cortado, créditos burocráticos repetidos e hashtags gigantes. tidy_music_title corrige parênteses simples, PT-BR e Fansing Cover; video_title usa sufixo (Letra), limita tamanho e tenta evitar corte no meio de palavras. natural_video_description retira identificação redundante pelo nome de arquivo quando normalizada coincide com título, omite origem de letra desconhecida, simplifica texto automático dos grupos de clipes (mantém autoria/licença não confirmadas) e aviso de direitos; preserva créditos conhecidos e comentários pessoais. music_hashtags separa termos do título, subtítulo, nomes ligados por & e versão PTBR; remove hashtags antigas longas derivadas do mesmo título e reúne hashtags numa linha. Sem confirmação externa dos autores, sem teste integral em Windows ou envio YouTube. Commit funcional 23685b90f0471b7af1603c9837fd50183904fdcc.
