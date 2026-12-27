package com.sergio.multidownload.ui.vault;

import android.app.Activity;
import android.view.View;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.utils.vault.VaultNames;

import org.json.JSONObject;

import java.util.List;

/** Grelha de imagens: celulas recicladas pelo GridView,
 *  placeholder (cadeado) no instante da ligacao e capa
 *  desencriptada amostrada em fundo com cache. */
public final class VaultImageAdapter extends BaseAdapter {
    public interface Host {
        void loadThumb(ImageView view, JSONObject item);
        boolean selectionMode();
        java.util.Set<String> selectedIds();
    }

    private final Activity activity;
    private final Host host;
    private final List<JSONObject> items;

    public VaultImageAdapter(Activity activity, Host host,

            List<JSONObject> items) {

        this.activity = activity;

        this.host = host;
        this.items = items;
    }

    @Override public int getCount() { return items.size(); }
    @Override public Object getItem(int pos) {
        return items.get(pos);
    }
    @Override public long getItemId(int pos) { return pos; }

    @Override
    public View getView(int pos, View convertView,
                        android.view.ViewGroup parent) {
        View cell = convertView;
        if (cell == null) {
            cell = activity.getLayoutInflater().inflate(
                    R.layout.item_vault_image, parent, false);
        }
        JSONObject item = items.get(pos);
        ImageView thumb = cell.findViewById(
                R.id.vault_image_thumb);
        // Placeholder ja, antes de qualquer trabalho: a
        // celula reciclada nunca mostra a imagem anterior.
        // Placeholder na hora enquanto a capa carrega.
        VaultCover.coverPlaceholder(activity, thumb, true);
        host.loadThumb(thumb, item);
        ((TextView) cell.findViewById(R.id.vault_image_name))
                .setText(VaultNames.stripExtension(
                        item.optString("name", "imagem")));
        String id = item.optString("id", "");
        CheckBox check = cell.findViewById(
                R.id.vault_image_check);
        check.setVisibility(host.selectionMode()
                ? View.VISIBLE : View.GONE);
        check.setChecked(host.selectedIds().contains(id));
        check.setClickable(false);
        check.setFocusable(false);
        // Clique/longo tratados pelo GridView (bind()).
        return cell;
    }
}
