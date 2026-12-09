# Kuro Lyrics — Recomeço 0.1

Branch de reconstrução: recomeco. A versão 3.33 e seu histórico permanecem na main; não apagar dados ou instalações anteriores.
Último commit funcional do app: 1e417c2f473bf0f5c5385b2156b6e118a17946bb.

## Escopo atual
Primeira etapa: selecionar uma pasta local, localizar arquivos .zip (inclusive maiúsculas e subpastas), mostrar caminhos relativos e total, permitir atualizar a lista. A varredura ocorre em thread separada; não segue links simbólicos, não extrai nem altera arquivos. Não analisa o conteúdo dos ZIPs, não importa clipes e não usa IA ou YouTube.
O app.py novo usa somente Python e Tkinter; os demais arquivos herdados da main não participam desta etapa. Abrir com ABRIR_RECOMECO.bat (Python 3.12 instalado com Tkinter). Não usar o atualizador antigo, que busca main.

## Testes realizados
Compilação Python e teste Tk 8.6 real sob Xvfb/Linux: seleção de pasta simulada pelo diálogo, ZIPs em subpastas e extensão maiúscula, exclusão de links simbólicos e arquivo não ZIP, contagem, atualização da lista. O hash Git do app testado corresponde ao publicado. Windows não testado.

## Próximos passos
Aguardar solicitação da próxima funcionalidade; adicionar uma etapa por vez e testar. Não publicar mídias, credenciais, tokens, caminhos pessoais ou preferências. Não acessar computador ou conta YouTube do usuário. Preservar arquivos originais e não inventar testes.
