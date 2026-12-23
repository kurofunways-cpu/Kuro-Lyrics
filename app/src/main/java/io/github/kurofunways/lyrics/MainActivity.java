package io.github.kurofunways.lyrics;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.view.WindowInsets;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.text.TextUtils;
import android.graphics.drawable.GradientDrawable;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int PICK_FOLDER = 10;
    private static final int INSTALL_PERMISSION = 11;
    private final ExecutorService updateWorker = Executors.newSingleThreadExecutor();
    private Button updateButton;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Uri folder;
    private Button choose, refresh, analyze;
    private java.util.Map<String,String> archiveIds=java.util.Collections.emptyMap();
    private java.util.Map<String,String> parentIds=java.util.Collections.emptyMap();
    private TextView location, status;
    private Cinema.ArchiveAdapter adapter;
    private boolean scanning;

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private TextView label(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value); view.setTextSize(size); view.setTextColor(color);
        return view;
    }
    private void addLabel(LinearLayout layout, TextView view, int top, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(top); p.bottomMargin = dp(bottom); layout.addView(view, p);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Cinema.BACKGROUND);
        root.setPadding(dp(16), dp(10), dp(16), dp(10));
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(dp(16)+bars.left, dp(10)+bars.top, dp(16)+bars.right, dp(10)+bars.bottom);
            } else {
                v.setPadding(dp(16)+insets.getSystemWindowInsetLeft(), dp(10)+insets.getSystemWindowInsetTop(), dp(16)+insets.getSystemWindowInsetRight(), dp(10)+insets.getSystemWindowInsetBottom());
            }
            return WindowInsets.CONSUMED;
        });
        setContentView(root);
        root.requestApplyInsets();
        boolean compact = getResources().getConfiguration().screenHeightDp < 600;
        FrameLayout hero = new FrameLayout(this);
        hero.setBackground(Cinema.round(this, 0xff221219, 18));
        hero.setClipToOutline(true);
        root.addView(hero, new LinearLayout.LayoutParams(-1, dp(compact ? 90 : 144)));
        Cinema.Scene banner = new Cinema.Scene(this, 0);
        banner.setHero(true);
        hero.addView(banner, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout heading = new LinearLayout(this);
        heading.setOrientation(LinearLayout.VERTICAL);
        heading.setGravity(Gravity.BOTTOM);
        heading.setPadding(dp(16), dp(10), dp(16), dp(14));
        hero.addView(heading, new FrameLayout.LayoutParams(-1, -1));
        TextView eyebrow = label("K U R O   /   S T U D I O", 10, 0xfff6a0a8);
        eyebrow.setTypeface(null, Typeface.BOLD);
        addLabel(heading, eyebrow, 0, 3);
        TextView title = label("KURO LYRICS", compact ? 23 : 29, Color.WHITE);
        title.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        addLabel(heading, title, 0, 2);
        addLabel(heading, label("Biblioteca de animações  ·  "+BuildConfig.VERSION_NAME, 12, 0xffe6d9db), 0, 0);

        choose = Cinema.button(this, "Escolher pasta", true);
        LinearLayout.LayoutParams chooseParams = new LinearLayout.LayoutParams(-1, dp(50));
        chooseParams.topMargin = dp(12);
        root.addView(choose, chooseParams);
        choose.setOnClickListener(v -> pickFolder());

        LinearLayout folderRow = new LinearLayout(this);
        folderRow.setGravity(Gravity.CENTER_VERTICAL);
        folderRow.setOrientation(LinearLayout.HORIZONTAL);
        folderRow.setPadding(dp(12), dp(3), dp(4), dp(3));
        folderRow.setBackground(Cinema.round(this, 0xff181519, 13));
        LinearLayout.LayoutParams folderParams = new LinearLayout.LayoutParams(-1, -2);
        folderParams.topMargin = dp(8);
        root.addView(folderRow, folderParams);
        LinearLayout folderInfo = new LinearLayout(this);
        folderInfo.setOrientation(LinearLayout.VERTICAL);
        folderRow.addView(folderInfo, new LinearLayout.LayoutParams(0, -2, 1));
        addLabel(folderInfo, label("PASTA ATUAL", 10, 0xffa89ca3), 0, 2);
        location = label("Nenhuma pasta selecionada", 14, Color.WHITE);
        location.setMaxLines(2); location.setEllipsize(TextUtils.TruncateAt.END);
        folderInfo.addView(location);
        refresh = Cinema.button(this, "Atualizar lista", false);
        refresh.setTextSize(12);
        refresh.setEnabled(false);
        folderRow.addView(refresh, new LinearLayout.LayoutParams(-2, dp(44)));
        refresh.setOnClickListener(v -> scan());

        TextView libraryTitle = label("Minha biblioteca", 20, Color.WHITE);
        libraryTitle.setTypeface(null, Typeface.BOLD);
        addLabel(root, libraryTitle, compact ? 10 : 18, 2);
        status = label("Escolha a pasta que contém os ZIPs de animações.", 13, 0xffc7b9bf);
        addLabel(root, status, 0, 8);
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setCacheColorHint(Color.TRANSPARENT);
        list.setPadding(0, 0, 0, dp(4));
        list.setClipToPadding(false);
        adapter = new Cinema.ArchiveAdapter(this);
        adapter.setBanner(banner);
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));

        Button generate = Cinema.button(this,"Gerar vídeo · Letra manual",true);
        root.addView(generate,new LinearLayout.LayoutParams(-1,dp(48)));
        generate.setOnClickListener(v->{
            Intent intent=new Intent(this,LyricsActivity.class);
            if(folder!=null)intent.putExtra("libraryTree",folder.toString());
            startActivity(intent);
        });

        analyze = Cinema.button(this, "Analisar ZIPs", false);
        analyze.setEnabled(false);
        root.addView(analyze, new LinearLayout.LayoutParams(-1, dp(48)));
        analyze.setOnClickListener(v -> chooseArchiveForAnalysis());

        updateButton = Cinema.button(this, "Atualizar aplicativo", true);
        LinearLayout.LayoutParams updateParams = new LinearLayout.LayoutParams(-1, dp(48));
        updateParams.topMargin = dp(8);
        root.addView(updateButton, updateParams);
        updateButton.setOnClickListener(v -> checkUpdate());
        TextView footer = label("Biblioteca local  ·  Prévia offline", 11, 0xffa89ca3);
        footer.setGravity(Gravity.CENTER);
        addLabel(root, footer, 7, 0);
        String saved = getPreferences(MODE_PRIVATE).getString("folder", null);
        if (saved != null) { folder = Uri.parse(saved); scan(); }
        String interrupted = WorkService.interrupted(this);
        if (interrupted != null) new android.app.AlertDialog.Builder(this).setTitle("Tarefa interrompida")
            .setMessage(interrupted + " Inicie de novo quando quiser.").setPositiveButton("Entendi", null).show();
    }

    private void chooseArchiveForAnalysis(){
        if(folder==null || archiveIds.isEmpty()) return;
        String[] names=archiveIds.keySet().toArray(new String[0]);
        java.util.Arrays.sort(names,String.CASE_INSENSITIVE_ORDER);
        new android.app.AlertDialog.Builder(this).setTitle("Escolha o ZIP para analisar")
            .setItems(names,(dialog,which)->{
                Uri document=DocumentsContract.buildDocumentUriUsingTree(folder,archiveIds.get(names[which]));
                Intent intent=new Intent(this,AnalysisActivity.class);
                intent.setData(document);
                intent.putExtra("archiveName",names[which]);
                intent.putExtra("parentUri",DocumentsContract.buildDocumentUriUsingTree(folder,parentIds.get(names[which])).toString());
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivityForResult(intent,12);
            }).setNegativeButton("Cancelar",null).show();
    }

    private void pickFolder() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try { startActivityForResult(intent, PICK_FOLDER); }
        catch (RuntimeException ex) { status.setText("Seletor de pastas indisponível neste aparelho."); }
    }
    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 12) { if(resultCode==RESULT_OK)scan(); return; }
        if (requestCode == INSTALL_PERMISSION) {
            if (Build.VERSION.SDK_INT >= 26 && getPackageManager().canRequestPackageInstalls()) openInstaller();
            else android.widget.Toast.makeText(this, "Instalação não autorizada.", android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        if (requestCode != PICK_FOLDER || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri selected = data.getData();
        boolean persisted = false;
        try {
            getContentResolver().takePersistableUriPermission(selected, data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION));
            persisted = true;
        } catch (SecurityException ex) { /* Session access may still be available. */ }
        if (folder != null && !folder.equals(selected)) {
            try { getContentResolver().releasePersistableUriPermission(folder, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION); }
            catch (SecurityException ex) { /* Not previously persisted. */ }
        }
        folder = selected;
        if (persisted) getPreferences(MODE_PRIVATE).edit().putString("folder", folder.toString()).apply();
        else getPreferences(MODE_PRIVATE).edit().remove("folder").apply();
        scan();
    }
    static List<ZipScanner.Entry> children(android.content.ContentResolver resolver, Uri tree, String id) throws Exception {
        Uri query = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id);
        String[] columns = {DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE};
        List<ZipScanner.Entry> rows = new ArrayList<>();
        try (Cursor cursor = resolver.query(query, columns, null, null, null)) {
            if (cursor == null) throw new IllegalStateException("Pasta inacessível.");
            while (cursor.moveToNext()) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                rows.add(new ZipScanner.Entry(cursor.getString(0), cursor.getString(1), DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(2))));
            }
        }
        return rows;
    }
    private String displayName(Uri tree, String id) {
        Uri document = DocumentsContract.buildDocumentUriUsingTree(tree, id);
        try (Cursor cursor = getContentResolver().query(document, new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && cursor.getString(0) != null) return cursor.getString(0);
        } catch (RuntimeException ex) { /* Fall back to the provider identifier. */ }
        return "Pasta selecionada";
    }
    private void scan() {
        if (folder == null || scanning || isDestroyed()) return;
        final Uri tree = folder;
        scanning = true; choose.setEnabled(false); refresh.setEnabled(false); analyze.setEnabled(false); archiveIds=java.util.Collections.emptyMap();
        adapter.resetCovers(); adapter.clear(); location.setText("Pasta selecionada"); status.setText("Localizando ZIPs...");
        worker.execute(() -> {
            try {
                String id = DocumentsContract.getTreeDocumentId(tree);
                String name = displayName(tree, id);
                ZipScanner.Result result = ZipScanner.scan(id, child -> children(getContentResolver(),tree, child));
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    location.setText(name);
                    archiveIds=new java.util.HashMap<>(result.documentIds);
                    parentIds=new java.util.HashMap<>(result.parentIds);
                    adapter.setDocuments(tree, result.documentIds);
                    adapter.addAll(result.archives);
                    status.setText(result.archives.size() + (result.archives.size() == 1 ? " pacote ZIP" : " pacotes ZIP") + (result.inaccessible > 0 ? " · " + result.inaccessible + " pasta(s) inacessível(is)." : " · Biblioteca local"));
                    endScan();
                });
            } catch (Exception ex) {
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    status.setText("Não foi possível ler a pasta. Selecione novamente.");
                    endScan();
                });
            }
        });
    }
    private void endScan() { scanning = false; choose.setEnabled(true); refresh.setEnabled(folder != null); analyze.setEnabled(!archiveIds.isEmpty()); }

    private void updateMessage(String message) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show();
    }
    private void openInstaller() {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
                startActivityForResult(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())), INSTALL_PERMISSION);
            } else AppUpdater.install(this);
        } catch (RuntimeException ex) { updateMessage("Não foi possível abrir o instalador."); }
    }
    private void checkUpdate() {
        if (!updateButton.isEnabled() || isDestroyed()) return;
        updateButton.setEnabled(false);
        updateButton.setText("Verificando e baixando...");
        updateWorker.execute(() -> {
            try {
                boolean available = AppUpdater.prepare(this);
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    resetUpdateButton();
                    if (available) openInstaller();
                    else updateMessage("Você já está na versão mais recente.");
                });
            } catch (Exception ex) {
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    resetUpdateButton();
                    updateMessage("Atualização: " + ex.getMessage());
                });
            }
        });
    }
    private void resetUpdateButton() { updateButton.setText("Atualizar aplicativo"); updateButton.setEnabled(true); }
    @Override protected void onDestroy() { worker.shutdownNow(); updateWorker.shutdownNow(); if (adapter != null) adapter.closeCovers(); super.onDestroy(); }
}
