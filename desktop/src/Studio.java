package io.github.kurofunways.lyrics;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.*;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import org.json.*;
import static io.github.kurofunways.lyrics.RuntimeFiles.*;
import static io.github.kurofunways.lyrics.Theme.*;
import static javax.swing.SwingUtilities.invokeLater;

/** All control state belongs to the Swing event thread. Large jobs are serialized. */
public final class Studio extends JPanel {
    private final Path work;
    private final Path draft=home.resolve("project.json");
    private final Media media;
    private final ExecutorService queue=Executors.newSingleThreadExecutor();
    private volatile Thread active;
    private boolean busy,closing,dirty,sliding;
    private final JPanel pages=panel(new CardLayout());
    private final String[] steps={"Música","Biblioteca","Sincronizar","Exportar"};
    private final JButton[] nav=new JButton[steps.length];
    private final JLabel status=label("Escolha uma música ou importe pelo link.",14,MUTED),
        source=label("Nenhuma mídia aberta",14,INK),count=label("Nenhum ZIP selecionado",14,MUTED),
        focus=label("Selecione um verso",18,INK),clock=label("00:00.00  /  00:00.00",14,MUTED),
        lyric=label(" ",17,INK),summary=label("",15,MUTED),song=label("",19,INK),
        pathLabel=label("Selecione a pasta que contém os ZIPs.",14,MUTED);
    private final JButton cancel=button("Cancelar",false,()->{Thread t=active;if(t!=null)t.interrupt();}),
        play=button("Reproduzir",false,this::toggle);
    private final JProgressBar spinner=new JProgressBar();
    private final JTextField link=field("https://www.letras.mus.br/artista/musica/"),
        youtube=field("Link do YouTube, se necessário"),title=field("Título"),artist=field("Artista"),
        direct=field("URL HTTPS de áudio autorizado"),key=field("ID Jamendo"),filter=field("Filtrar por ZIP, arquivo ou categoria");
    private final JTextArea text=new JTextArea();
    private final JSlider slider=new JSlider(0,10000,0);
    private final JSpinner interval=new JSpinner(new SpinnerNumberModel(2.0,.1,60.0,.1));
    private final JCheckBox deep=new JCheckBox("Análise profunda"),fast=new JCheckBox("Cortes rápidos quando houver mais mídias do que segundos");
    private final Stage screen=new Stage("Kuro Lyrics","Prévia da música",180),
        thumb=new Stage("Cenas","Fotos e vídeos dos ZIPs",250);
    private final DefaultListModel<BackgroundClips.Scene> items=new DefaultListModel<>();
    private final JList<BackgroundClips.Scene> list=new JList<>(items);
    private final Deque<LyricTiming.Edit> undo=new ArrayDeque<>();
    private final javax.swing.Timer tick=new javax.swing.Timer(100,e->refresh());
    private final javax.swing.Timer autosave=new javax.swing.Timer(1800,e->saveDraft());
    private final javax.swing.Timer debounce=new javax.swing.Timer(200,e->preview());
    private Library library;
    private Path root,mediaPath,previewFile,lastOutput;
    private Player player,clip;
    private Online online;
    private int page;
    private final JButton openResult=button("Abrir MP4",false,()->open(lastOutput));
    private final JButton showResult=button("Ver pasta",false,()->{if(lastOutput!=null)open(lastOutput.getParent());});

    Studio(Path work){
        super(new BorderLayout());
        this.work=work;media=new Media(work,this::message);
        setBackground(BG);
        JPanel bar=panel(new BorderLayout());bar.setBackground(SIDE);bar.setOpaque(true);
        bar.setPreferredSize(new Dimension(206,0));bar.setBorder(new EmptyBorder(27,16,20,16));
        JLabel brand=label(" Kuro Lyrics",21,INK);
        brand.setIcon(new ImageIcon(icon().getScaledInstance(36,36,Image.SCALE_SMOOTH)));
        JPanel left=panel(new GridLayout(0,1,0,9));
        left.add(brand);left.add(label("  ESTÚDIO   /   0."+version,12,ROSE));
        for(int i=0;i<nav.length;i++){
            int n=i;
            nav[i]=button("0"+(i+1)+"    "+steps[i],false,()->showPage(n));
            nav[i].setHorizontalAlignment(SwingConstants.LEFT);left.add(nav[i]);
        }
        bar.add(left,BorderLayout.NORTH);
        bar.add(button("Atualizar aplicativo",false,this::updateApp),BorderLayout.SOUTH);
        add(bar,BorderLayout.WEST);
        pages.setBorder(new EmptyBorder(25,28,18,28));
        pages.add(music(),"0");pages.add(collection(),"1");pages.add(editor(),"2");pages.add(output(),"3");
        cancel.setVisible(false);spinner.setVisible(false);spinner.setPreferredSize(new Dimension(104,6));
        JPanel feedback=border(null,status,null);
        feedback.setBorder(new EmptyBorder(8,28,12,22));feedback.setPreferredSize(new Dimension(10,62));
        feedback.add(row(spinner,cancel),BorderLayout.EAST);
        add(border(null,pages,feedback),BorderLayout.CENTER);
        showPage(0);
        text.getDocument().addDocumentListener(change(()->dirty=true));
        debounce.setRepeats(false);tick.start();autosave.start();
        bind("F5",this::toggle);bind("F6",()->mark(0));bind("F7",()->mark(1));
        bind("alt LEFT",()->step(-1));bind("alt RIGHT",()->step(1));
        bind("control S",this::saveLrc);
    }
    private static javax.swing.event.DocumentListener change(Runnable r){
        return new javax.swing.event.DocumentListener(){
            public void changedUpdate(javax.swing.event.DocumentEvent e){r.run();}
            public void insertUpdate(javax.swing.event.DocumentEvent e){r.run();}
            public void removeUpdate(javax.swing.event.DocumentEvent e){r.run();}
        };
    }
    private void bind(String key,Runnable r){
        getInputMap(WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(key),key);
        getActionMap().put(key,new AbstractAction(){public void actionPerformed(ActionEvent e){if(!busy&&page==2)r.run();}});
    }
    private static JPanel grid(int columns,JComponent... parts){return panel(new GridLayout(0,columns,10,9),parts);}
    private static JTextArea note(String msg){
        JTextArea a=new JTextArea(msg);a.setForeground(MUTED);a.setOpaque(false);a.setLineWrap(true);a.setWrapStyleWord(true);
        a.setEditable(false);a.setFocusable(false);a.setFont(new Font("Dialog",Font.PLAIN,14));a.setColumns(42);return a;
    }
    private static JComponent scroll(JComponent panel){
        JScrollPane s=new JScrollPane(panel);s.getVerticalScrollBar().setUnitIncrement(18);s.getViewport().setBackground(BG);
        s.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);return s;
    }
    void showPage(int n){
        if(page!=n){
            if(player!=null)player.pause();
            if(online!=null&&online.playing)online.toggle();
            stopPreview();
        }
        page=n;
        for(int i=0;i<nav.length;i++){nav[i].setBackground(n==i?new Color(0x632239):SIDE);nav[i].setForeground(n==i?INK:MUTED);}
        ((CardLayout)pages.getLayout()).show(pages,""+n);
        if(n==1)debounce.restart();
        if(n==2)refresh();
        if(n==3){
            song.setText(source.getText());
            var f=LyricTiming.focus(text.getText(),0);
            summary.setText(f.marked+" de "+f.total+" versos marcados    /    "+count.getText());
        }
    }
    private JComponent music(){
        Stage hero=new Stage("Crie seu vídeo com letra","Combine sua música com as cenas da biblioteca.",155);
        JPanel advanced=grid(2,title,artist,direct,key);advanced.setVisible(false);
        JButton options=button("Mais opções",false,()->{advanced.setVisible(!advanced.isVisible());revalidate();});
        JPanel fields=border(grid(1,link,youtube),advanced,null);
        JPanel web=card(label("Importar pelo link",19,INK),fields,
            row(button("Buscar música e letra",true,this::fetch),options,button("Player online",false,this::openOnline)));
        JPanel local=card(label("Arquivo do computador",19,INK),source,
            row(button("Abrir áudio ou vídeo",false,this::chooseSource),button("Importar letra",false,this::loadText),
                button("Abrir rascunho",false,this::restore)));
        JPanel body=border(hero,web,local);
        body.addComponentListener(new ComponentAdapter(){public void componentResized(ComponentEvent e){
            int h=pages.getHeight()<650?86:135;
            if(hero.getPreferredSize().height!=h){hero.setPreferredSize(new Dimension(320,h));hero.revalidate();}
        }});
        return border(null,scroll(border(body,null,null)),row(button("Escolher ZIPs",false,()->showPage(1)),
            button("Ir para a sincronização",true,()->showPage(2)),label("Use conteúdo autorizado.",13,MUTED)));
    }
    private JComponent collection(){
        list.setFixedCellHeight(64);list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer((box,s,index,selected,hasFocus)->{
            JLabel item=label(s.name,14,INK),type=label((s.image?"Foto":"Vídeo")+"   /   "+Path.of(s.archive).getFileName()+"   ·   "+String.join(", ",s.tags.keySet()),12,MUTED);
            JPanel tile=grid(1,item,type);tile.setOpaque(true);tile.setBorder(new EmptyBorder(6,12,6,8));
            tile.setBackground(selected?new Color(0x69223B):index%2==0?CARD:SIDE);
            return tile;
        });
        list.addListSelectionListener(e->{if(!e.getValueIsAdjusting()&&!busy&&page==1)debounce.restart();});
        filter.getDocument().addDocumentListener(change(this::filterList));
        JPanel heading=border(label("Biblioteca de cenas",27,INK),pathLabel,
            row(button("Escolher pasta",true,this::folder),button("Atualizar",false,()->scan(root)),
                button("Analisar ZIPs",false,this::analyze),deep));
        JPanel browser=border(filter,new JScrollPane(list),count);
        JPanel preview=border(null,thumb,border(grid(2,button("Anterior",false,()->move(-1)),button("Próximo",false,()->move(1)),
            button("Reproduzir",false,()->{if(clip!=null){if(clip.playing())clip.pause();else clip.play();}}),
            button("Categorias",false,this::correct)),null,button("Excluir do ZIP",false,this::deleteEntry)));
        JSplitPane split=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,browser,preview);
        split.setResizeWeight(.54);split.setDividerSize(14);split.setBorder(null);
        browser.setMinimumSize(new Dimension(240,150));preview.setMinimumSize(new Dimension(260,180));
        return border(heading,split,row(button("Sincronizar letra",true,()->showPage(2)),
            label("A montagem usa todos os ZIPs, mesmo com filtro.",13,MUTED)));
    }
    private JComponent editor(){
        text.setBackground(CARD);text.setForeground(INK);text.setCaretColor(ROSE);text.setSelectionColor(new Color(0x74324A));
        text.setFont(new Font("Dialog",Font.PLAIN,17));text.setMargin(new Insets(14,14,14,14));
        text.setTabSize(4);text.setLineWrap(true);text.setWrapStyleWord(true);
        text.addCaretListener(e->{var f=LyricTiming.focus(text.getText(),text.getCaretPosition());
            focus.setText(f.current.isBlank()?"Clique em um verso para marcar":f.current);focus.setToolTipText(f.current);});
        slider.addChangeListener(e->{if(!sliding&&!slider.getValueIsAdjusting())seek(slider.getValue()*duration()/10000);});
        JPanel editor=border(label("Letra  /  uma linha por verso",14,MUTED),new JScrollPane(text),
            row(button("Importar",false,this::loadText),button("Salvar LRC",false,this::saveLrc)));
        JPanel timeline=border(lyric,slider,clock);lyric.setForeground(ROSE);
        interval.setToolTipText("Intervalo de busca em segundos");
        JPanel playback=border(null,screen,border(timeline,null,grid(2,play,interval,button("Voltar",false,()->step(-1)),button("Avançar",false,()->step(1)))));
        JPanel controls=border(focus,grid(4,button("Marcar  F6",true,()->mark(0)),button("Pausa  F7",false,()->mark(1)),
            button("−0,25 s",false,()->mark(-250)),button("+0,25 s",false,()->mark(250)),
            button("Verso anterior",false,()->verse(-1)),button("Próximo verso",false,()->verse(1)),button("Desfazer",false,this::undo),
            button("Exportar",true,()->showPage(3))),label("F5  reproduzir ou pausar     ·     Alt + setas  buscar pelo intervalo em segundos     ·     Ctrl + S  salvar LRC",13,MUTED));
        return border(label("Sincronizar letra",27,INK),grid(2,editor,playback),controls);
    }
    private JComponent output(){
        JPanel box=card(song,border(summary,grid(1,fast,note("Cortes rápidos podem causar flashes. A montagem usa a análise salva e silencia os clipes. Se a origem já tiver vídeo, a imagem original será mantida.")),null),
            row(button("Gerar e salvar MP4",true,this::render),button("Salvar LRC",false,this::saveLrc)));
        JPanel result=card(label("Resultado",18,INK),row(openResult,showResult),null);
        openResult.setEnabled(false);showResult.setEnabled(false);
        return border(label("Exportar vídeo",27,INK),scroll(border(border(box,result,null),null,null)),
            row(button("Voltar à letra",false,()->showPage(2))));
    }
    private void message(String msg){invokeLater(()->{status.setText(msg.replace('\n',' '));status.setToolTipText(msg);});}
    private void error(Exception ex){
        String s=Objects.toString(ex.getMessage(),ex.getClass().getSimpleName());message(s);
        if(!closing){JTextArea info=note(s);info.setColumns(42);JOptionPane.showMessageDialog(this,info,"Kuro Lyrics",JOptionPane.WARNING_MESSAGE);}
    }
    private void enableTree(Component c,boolean enabled){
        c.setEnabled(enabled);
        if(c instanceof Container parent)for(Component child:parent.getComponents())enableTree(child,enabled);
    }
    private <T>void job(String label,Callable<T> action,Consumer<T> success){
        if(busy||closing)return;
        busy=true;debounce.stop();message(label);enableTree(pages,false);
        for(JButton b:nav)b.setEnabled(false);
        cancel.setVisible(true);spinner.setVisible(true);spinner.setIndeterminate(true);
        queue.submit(()->{
            active=Thread.currentThread();
            try{
                T result=action.call();
                invokeLater(()->{if(!closing){finished();success.accept(result);}});
            }catch(Throwable failure){
                boolean canceled=Thread.currentThread().isInterrupted()||failure instanceof InterruptedException;
                invokeLater(()->{if(!closing){finished();if(canceled)message("Operação cancelada.");else error(failure instanceof Exception e?e:new IOException(failure));}});
            }finally{active=null;}
        });
    }
    private void finished(){
        busy=false;enableTree(pages,true);for(JButton b:nav)b.setEnabled(true);
        openResult.setEnabled(lastOutput!=null);showResult.setEnabled(lastOutput!=null);
        cancel.setVisible(false);spinner.setVisible(false);spinner.setIndeterminate(false);
    }
    private void open(Path p){try{if(p!=null)Desktop.getDesktop().open(p.toFile());}catch(Exception e){error(e);}}
    private void updateApp(){
        job("Consultando versão…",()->RuntimeFiles.update(this::message),file->{
            if(file==null)message("Versão 0."+version+" atualizada.");
            else{message("Atualização verificada. Extraia a nova versão e abra Kuro Lyrics.exe.");open(file.getParent());}
        });
    }
    private Path choose(String description,String... extensions){
        JFileChooser chooser=new JFileChooser();
        chooser.setFileFilter(new FileNameExtensionFilter(description,extensions));
        return chooser.showOpenDialog(this)==JFileChooser.APPROVE_OPTION?chooser.getSelectedFile().toPath():null;
    }
    private Path saveAs(String ext){
        JFileChooser chooser=new JFileChooser();
        chooser.setFileFilter(new FileNameExtensionFilter(ext.toUpperCase(Locale.ROOT),ext));
        String name=mediaPath==null?"Kuro-Lyrics":mediaPath.getFileName().toString().replaceFirst("\\.[^.]*$","")+"_lyrics";
        chooser.setSelectedFile(new File(name+"."+ext));
        if(chooser.showSaveDialog(this)!=JFileChooser.APPROVE_OPTION)return null;
        Path file=chooser.getSelectedFile().toPath();
        if(!file.toString().toLowerCase(Locale.ROOT).endsWith("."+ext))file=Path.of(file+"."+ext);
        if(Files.exists(file)&&JOptionPane.showConfirmDialog(this,"Substituir o arquivo existente?","Salvar",JOptionPane.YES_NO_OPTION)!=0)return null;
        return file;
    }
    private void folder(){
        JFileChooser chooser=new JFileChooser();chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if(chooser.showOpenDialog(this)==JFileChooser.APPROVE_OPTION)scan(chooser.getSelectedFile().toPath());
    }
    private void scan(Path folder){
        if(folder==null){message("Escolha a pasta dos ZIPs.");return;}
        stopPreview();
        job("Lendo os ZIPs e as subpastas…",()->new Library(folder),result->{
            library=result;root=folder;pathLabel.setText(folder.toString());dirty=true;
            filter.setText("");filterList();message(count.getText()+"  ·  "+result.skipped+" indisponíveis");
        });
    }
    private void filterList(){
        items.clear();
        if(library==null)return;
        String q=MusicLink.normalized(filter.getText());
        for(var s:library.scenes)if(q.isEmpty()||MusicLink.normalized(Path.of(s.archive).getFileName()+" "+s.name+" "+String.join(" ",s.tags.keySet())).contains(q))items.addElement(s);
        count.setText(library.packages+" ZIPs  ·  "+library.scenes.size()+" mídias");
        if(!items.isEmpty())list.setSelectedIndex(0);else stopPreview();
    }
    private void stopPreview(){
        debounce.stop();
        if(clip!=null)clip.close();clip=null;
        if(previewFile!=null)previewFile.toFile().delete();previewFile=null;thumb.set(null);
    }
    private void move(int direction){
        int next=list.getSelectedIndex()+direction;
        if(next>=0&&next<items.size()){list.setSelectedIndex(next);list.ensureIndexIsVisible(next);}
    }
    private record Preview(Path file,Player player,java.awt.image.BufferedImage image){}
    private void preview(){
        if(busy||page!=1||closing)return;
        stopPreview();
        var scene=list.getSelectedValue();if(scene==null)return;
        Library lib=library;
        queue.submit(()->{
            Path tmp=null;
            try{
                tmp=lib.extract(scene,work);
                Preview result=scene.image?new Preview(tmp,null,media.frame(tmp,0,800)):new Preview(tmp,Player.load(media,tmp),null);
                invokeLater(()->{
                    if(closing||page!=1||list.getSelectedValue()!=scene||busy){
                        if(result.player!=null)result.player.close();result.file.toFile().delete();return;
                    }
                    stopPreview();previewFile=result.file;clip=result.player;
                    if(clip!=null){clip.attach(thumb::set);clip.seek(Math.max(0,scene.tags.values().stream().findFirst().orElse(0L)));}
                    else thumb.set(result.image);
                    message(scene.name+"  ·  "+String.join(", ",scene.tags.keySet()));
                });
            }catch(Exception e){if(tmp!=null)tmp.toFile().delete();message("Prévia indisponível. "+e.getMessage());}
        });
    }
    private void analyze(){
        if(library==null||library.scenes.isEmpty()){message("Escolha a pasta com seus ZIPs.");return;}
        boolean temporal=deep.isSelected();stopPreview();
        job("Verificando modelos de IA…",()->new Analysis(media,temporal).analyze(library),msg->{filterList();message(msg);});
    }
    private void correct(){
        var scene=list.getSelectedValue();if(scene==null)return;
        try{
            java.util.Set<String> options=new TreeSet<>(scene.tags.keySet());
            for(Object group:new JSONObject(Files.readString(app.resolve("scene_labels.json"))).getJSONArray("groups"))
                options.add(((JSONObject)group).getString("label"));
            JPanel panel=panel(new GridLayout(0,3,6,6));
            List<JCheckBox> boxes=new ArrayList<>();
            for(String label:options){
                JCheckBox box=new JCheckBox(label,scene.tags.containsKey(label));boxes.add(box);panel.add(box);
            }
            if(JOptionPane.showConfirmDialog(this,panel,"Categorias da cena",JOptionPane.OK_CANCEL_OPTION)!=0)return;
            Map<String,Long> tags=new HashMap<>();
            for(var box:boxes)if(box.isSelected())tags.put(box.getText(),scene.tags.getOrDefault(box.getText(),clip==null?-1L:clip.ms()));
            library.label(scene,tags,true);list.repaint();message("Correção salva para a montagem.");
        }catch(Exception e){error(e);}
    }
    private void deleteEntry(){
        var scene=list.getSelectedValue();if(scene==null)return;
        if(JOptionPane.showConfirmDialog(this,note("Excluir “"+scene.name+"” do ZIP original? Esta ação é permanente."),"Excluir do ZIP",JOptionPane.YES_NO_OPTION)!=0)return;
        stopPreview();job("Verificando o novo ZIP…",()->{library.removeEntry(scene);return true;},v->{filterList();message("Entrada removida.");});
    }
    private void chooseSource(){
        Path file=choose("Música ou vídeo","mp3","mp4","m4a","mov","flac","ogg","wav","webm","mkv","aac","opus");
        if(file==null)return;
        job("Preparando a reprodução…",()->Player.load(media,file),p->{install(p,file.getFileName().toString());message("Mídia pronta. Importe a letra ou cole os versos no editor.");});
    }
    private void stopSource(){
        if(player!=null)player.close();player=null;
        if(online!=null)online.close();online=null;mediaPath=null;screen.set(null);
    }
    private void install(Player p,String name){
        stopSource();player=p;mediaPath=p.file;source.setText(name);
        player.attach(screen::set);dirty=true;
    }
    private String videoId(){return youtube.getText().isBlank()?YouTubeLink.known(link.getText()):YouTubeLink.parse(youtube.getText());}
    private record Imported(MusicImport.Result result,Player player){}
    private void fetch(){
        try{
            String url=link.getText().trim(),id=videoId(),t=title.getText(),a=artist.getText(),audio=direct.getText(),jam=key.getText();
            Path folder=home.resolve("imported-music");
            if(url.isBlank()&&id!=null){
                job("Importando áudio…",()->Player.load(media,media.download(folder.toFile(),id).toPath()),p->{
                    install(p,"YouTube · "+id);message("Áudio pronto. Importe a letra ou cole os versos.");});
                return;
            }
            MusicLink.parse(url,t,a);
            job("Buscando letra e gravação…",()->{
                var result=MusicImport.fetch(folder.toFile(),url,t,a,audio,jam,id,media::download);
                return new Imported(result,result.file==null?null:Player.load(media,result.file.toPath()));
            },imported->{
                var result=imported.result;
                if(result.file==null&&result.words==null){error(new IOException(result.message));return;}
                if(imported.player!=null)install(imported.player,result.name);
                else{stopSource();source.setText(result.name+"  ·  sem áudio");}
                if(result.words!=null){
                    String proposed=result.timing.suggest(result.words,duration());
                    setText(proposed==null?result.words:proposed);
                }else setText("");
                message(result.message);
                if(result.file==null&&id!=null)openOnline();else if(result.file!=null)showPage(2);
            });
        }catch(Exception e){error(e);}
    }
    private void openOnline(){
        try{
            String id=videoId();
            if(id==null)throw new IOException("Informe o link do YouTube para sincronizar online.");
            Online session=new Online(id);
            try{Desktop.getDesktop().browse(session.url());}catch(Exception e){session.close();throw e;}
            stopSource();online=session;source.setText("YouTube  ·  "+id);showPage(2);
            message("Inicie o vídeo no navegador. Mantenha a aba aberta ao marcar os versos.");
        }catch(Exception e){error(e);}
    }
    private void setText(String value){undo.clear();text.setText(value.replace("\r","").replace("\uFEFF",""));text.setCaretPosition(0);}
    private void loadText(){
        Path file=choose("Letra ou LRC","lrc","txt");
        if(file==null)return;
        try{
            if(Files.size(file)>500000)throw new IOException("Letra grande demais.");
            setText(Files.readString(file));message("Letra importada.");showPage(2);
        }catch(Exception e){error(e);}
    }
    private void saveDraft(){
        if(!dirty||busy)return;
        try{
            JSONObject data=new JSONObject().put("lyrics",text.getText()).put("cursor",text.getCaretPosition())
                .put("root",root==null?"":root.toString()).put("file",mediaPath==null?"":mediaPath.toString())
                .put("link",link.getText()).put("youtube",youtube.getText()).put("position",position());
            write(draft,data.toString());dirty=false;
        }catch(Exception e){message("Não foi possível salvar o rascunho.");}
    }
    private void restore(){
        try{
            if(!Files.isRegularFile(draft))throw new IOException("Não há rascunho salvo.");
            JSONObject data=new JSONObject(Files.readString(draft));
            String file=data.optString("file"),folder=data.optString("root");
            job("Abrindo rascunho…",()->{
                Library found=!folder.isBlank()&&Files.isDirectory(Path.of(folder))?new Library(Path.of(folder)):null;
                Player p=!file.isBlank()&&Files.isRegularFile(Path.of(file))?Player.load(media,Path.of(file)):null;
                return new Object[]{found,p};
            },r->{
                stopSource();library=(Library)r[0];root=library==null?null:Path.of(folder);
                pathLabel.setText(root==null?"Selecione sua pasta de ZIPs.":folder);filterList();
                source.setText("Nenhuma mídia aberta");
                if(r[1]!=null){install((Player)r[1],Path.of(file).getFileName().toString());player.seek(data.optLong("position"));}
                link.setText(data.optString("link"));youtube.setText(data.optString("youtube"));setText(data.optString("lyrics"));
                text.setCaretPosition(Math.min(text.getText().length(),Math.max(0,data.optInt("cursor"))));showPage(2);
                message(player==null?"Letra recuperada. Selecione a gravação.":"Rascunho recuperado.");
            });
        }catch(Exception e){error(e);}
    }
    private long position(){return online!=null?online.position:player!=null?player.ms():0;}
    private long duration(){return online!=null?online.duration:player!=null?player.info.ms():0;}
    private void toggle(){
        if(online!=null)online.toggle();
        else if(player!=null){if(player.playing())player.pause();else player.play();}
        else message("Abra uma gravação na etapa Música.");
    }
    private void seek(long value){if(online!=null)online.seek(value);else if(player!=null)player.seek(value);}
    private void step(int direction){seek(position()+Math.round(((Number)interval.getValue()).doubleValue()*1000)*direction);}
    private void refresh(){
        if(clip!=null&&clip.ended())clip.pause();
        if(page!=2)return;
        if(player!=null&&player.ended())player.pause();
        if(online!=null&&online.error!=0)message("Player indisponível. Abra uma gravação local.");
        long ms=position(),length=duration();
        play.setText((player!=null&&player.playing())||(online!=null&&online.playing)?"Pausar  F5":"Reproduzir  F5");
        clock.setText(LyricTiming.stamp(ms)+"   /   "+LyricTiming.stamp(length));
        if(!slider.getValueIsAdjusting()){
            sliding=true;slider.setValue(length==0?0:(int)(ms*10000/length));sliding=false;
        }
        String line=LyricTiming.active(text.getText(),ms);lyric.setText(line.isBlank()?" ":line);
    }
    private void verse(int direction){
        int p=LyricTiming.move(text.getText(),text.getCaretPosition(),direction);
        text.setCaretPosition(p);
        long at=LyricTiming.focus(text.getText(),p).time;if(at>=0)seek(at);
    }
    private void edit(LyricTiming.Edit e){text.setText(e.text);text.setCaretPosition(e.cursor);}
    private void mark(int mode){
        try{
            String raw=text.getText();int cursor=text.getCaretPosition();
            long time=position(),len=duration();
            if(len==0)throw new IOException("Abra uma gravação e inicie a reprodução.");
            var next=mode==0?LyricTiming.mark(raw,cursor,time,len):mode==1?LyricTiming.pause(raw,cursor,time,len):LyricTiming.adjust(raw,cursor,mode,len);
            undo.push(new LyricTiming.Edit(raw,cursor));if(undo.size()>60)undo.removeLast();
            edit(next);message("Marcação salva em "+LyricTiming.stamp(time));
        }catch(Exception e){message(e.getMessage());}
    }
    private void undo(){if(!undo.isEmpty())edit(undo.pop());}
    private void saveLrc(){
        try{
            String lrc=LyricTiming.export(text.getText(),duration());
            Path output=saveAs("lrc");if(output==null)return;
            write(output,lrc);message("LRC salvo em "+output);
        }catch(Exception e){error(e);}
    }
    private void render(){
        try{
            long expected=duration();
            String timed=LyricTiming.export(text.getText(),expected);
            boolean rapid=fast.isSelected();
            Path dest=saveAs("mp4");if(dest==null)return;
            String id=online==null?null:online.id;
            Path current=mediaPath;
            job("Preparando MP4…",()->{
                Path input=id==null?current:media.download(home.resolve("imported-music").toFile(),id).toPath();
                if(input==null||Math.abs(media.probe(input).ms()-expected)>1500)throw new IOException("Confira a duração da gravação antes de gerar o vídeo.");
                return Export.render(media,input,library,timed,rapid,dest);
            },result->{
                lastOutput=dest;openResult.setEnabled(true);showResult.setEnabled(true);
                message("MP4 salvo  ·  "+result);
            });
        }catch(Exception e){error(e);}
    }
    void close(){
        closing=true;tick.stop();autosave.stop();stopPreview();busy=false;saveDraft();stopSource();queue.shutdownNow();
        new Thread(()->{
            try{if(queue.awaitTermination(6,TimeUnit.SECONDS))RuntimeFiles.remove(work);}catch(Exception ignored){}
        }).start();
    }
    public static void main(String[] args)throws Exception{
        if(args.length==1&&"--smoke-test".equals(args[0])){
            System.setProperty("java.awt.headless","true");
            Theme.install();
            new JSONObject(Files.readString(app.resolve("scene_labels.json"))).getString("input");
            ai.onnxruntime.OrtEnvironment.getEnvironment();
            Class.forName("com.sun.net.httpserver.HttpServer");
            Files.writeString(app.resolve("smoke-ok.txt"),Integer.toString(version));
            return;
        }
        invokeLater(()->{
            try{
                Theme.install();Files.createDirectories(home);
                Studio studio=new Studio(Files.createTempDirectory(home,"session-"));
                JFrame window=new JFrame("Kuro Lyrics  ·  0."+version);
                window.setIconImage(icon());window.setContentPane(studio);
                window.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
                window.addWindowListener(new WindowAdapter(){public void windowClosing(WindowEvent e){studio.close();}});
                Rectangle bounds=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
                window.setMinimumSize(new Dimension(Math.min(980,bounds.width),Math.min(670,bounds.height)));
                window.setSize(Math.min(1190,bounds.width),Math.min(795,bounds.height));
                window.setLocationRelativeTo(null);window.setVisible(true);
            }catch(Throwable ex){JOptionPane.showMessageDialog(null,ex.toString(),"Kuro Lyrics",JOptionPane.ERROR_MESSAGE);}
        });
    }
}
