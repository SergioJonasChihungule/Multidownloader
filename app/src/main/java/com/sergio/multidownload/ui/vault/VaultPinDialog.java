package com.sergio.multidownload.ui.vault;

import android.app.Activity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.utils.vault.VaultCrypto;

import java.util.function.Function;

/**
 * Dialogo PIN personalizado do Cofre (estado + gestao):
 * abrir/criar, Trancar e Partilhar usam o mesmo dialogo.
 */
public final class VaultPinDialog {
    private final Activity activity;
    private final Function<Long, String> waitMessage;
    private State current;

    public VaultPinDialog(Activity activity,
                          Function<Long, String> waitMessage) {
        this.activity = activity;
        this.waitMessage = waitMessage;
    }

    public boolean isShowing() {
        return current != null && current.dialog != null
                && current.dialog.isShowing();
    }

    public static final class State {
        public android.app.AlertDialog dialog;
        public EditText input;
        public EditText newPin; // so Alterar PIN
        public EditText confirm;
        public TextView message;
        public TextView wait;
        public View progress;
        public TextView confirmButton;
        public TextView cancelButton;
        public boolean settled;
        public boolean externallyDismissed;
        public Runnable onExternalDismiss;
    }

    public interface Submit {
        void onSubmit(State current, String entered,
                      String confirmEntered);
    }

    public interface SubmitChange {
        void onSubmit(State current, String currentPin,
                      String newPin, String confirmNewPin);
    }

    /** Dialogo Alterar PIN: atual, novo e confirmar novo,
     *  mesmo estilo/FLAG_SECURE/bloqueio dos outros PIN. */
    public State showChangePin(long waitMs, SubmitChange onSubmit,
                               Runnable onCancel,
                               Runnable onExternalDismiss) {
        return showInternal(R.layout.dialog_change_pin,
                R.string.vault_change_pin,
                activity.getString(
                        R.string.vault_change_pin_message),
                true, true, R.string.vault_change_pin, waitMs,
                (pd, entered, confirmEntered) -> onSubmit.onSubmit(pd,
                        entered,
                        VaultCrypto.pinDigits(
                                pd.newPin.getText().toString()),
                        confirmEntered),
                onCancel, onExternalDismiss);
    }

    public State show(int titleRes,
                                    CharSequence message,
                                    boolean showConfirm,
                                    int confirmLabelRes,
                                    long waitMs,
                                    Submit onSubmit,
                                    Runnable onCancel,
                                    Runnable onExternalDismiss) {
        return showInternal(R.layout.dialog_pin, titleRes, message,
                showConfirm, false, confirmLabelRes, waitMs,
                onSubmit, onCancel, onExternalDismiss);
    }

    private State showInternal(int layoutRes, int titleRes,
                               CharSequence message,
                               boolean showConfirm, boolean changePin,
                               int confirmLabelRes, long waitMs,
                               Submit onSubmit, Runnable onCancel,
                               Runnable onExternalDismiss) {
        dismiss();
        View view = activity.getLayoutInflater().inflate(
                layoutRes, null);
        State pd = new State();
        pd.input = view.findViewById(R.id.pin_dialog_input);
        pd.newPin = view.findViewById(R.id.pin_dialog_new);
        pd.confirm = view.findViewById(R.id.pin_dialog_confirm);
        pd.message = view.findViewById(R.id.pin_dialog_message);
        pd.wait = view.findViewById(R.id.pin_dialog_wait);
        pd.progress = view.findViewById(R.id.pin_dialog_progress);
        pd.confirmButton = view.findViewById(
                R.id.pin_dialog_confirm_button);
        pd.cancelButton = view.findViewById(
                R.id.pin_dialog_cancel);
        pd.onExternalDismiss = onExternalDismiss;
        ((TextView) view.findViewById(R.id.pin_dialog_title))
                .setText(titleRes);
        if (message != null && message.length() > 0) {
            pd.message.setText(message);
            pd.message.setVisibility(View.VISIBLE);
        }
        pd.confirm.setVisibility(showConfirm
                ? View.VISIBLE : View.GONE);
        // Criacao nova: minimo 6 digitos. PIN existente
        // (4 ou 5 digitos de versoes anteriores) continua
        // a abrir/trancar/partilhar sem esta exigencia.
        if (!changePin) {
            pd.input.setHint(showConfirm
                    ? R.string.vault_pin_hint_create
                    : R.string.vault_pin_hint);
        }
        pd.confirmButton.setText(confirmLabelRes);
        if (waitMs > 0) {
            // Em espera pelo bloqueio escalonado: campo e
            // confirmar desactivados, tempo restante visivel.
            setError(pd, waitMessage.apply(waitMs));
            pd.input.setEnabled(false);
            if (pd.newPin != null) pd.newPin.setEnabled(false);
            pd.confirm.setEnabled(false);
            pd.confirmButton.setEnabled(false);
            pd.confirmButton.setAlpha(0.5f);
        }
        android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(activity)
                        .setView(view)
                        .create();
        pd.dialog = dialog;
        if (dialog.getWindow() != null) {
            // Fundo transparente: ve-se so o cartao arredondado,
            // como no dialogo de opcoes de download.
            dialog.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(
                            android.graphics.Color.TRANSPARENT));
            dialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams
                            .SOFT_INPUT_STATE_VISIBLE);
            // Como o painel do Cofre: sem capturas nem
            // miniatura nos recentes do sistema.
            dialog.getWindow().addFlags(
                    WindowManager.LayoutParams.FLAG_SECURE);
        }
        pd.confirmButton.setOnClickListener(v -> {
            if (pd.settled) return;
            onSubmit.onSubmit(pd,
                    VaultCrypto.pinDigits(pd.input.getText().toString()),
                    VaultCrypto.pinDigits(pd.confirm.getText().toString()));
        });
        TextView.OnEditorActionListener done =
                (v, actionId, event) -> {
                    pd.confirmButton.performClick();
                    return true;
                };
        if (!changePin) pd.input.setOnEditorActionListener(done);
        pd.confirm.setOnEditorActionListener(done);
        pd.cancelButton.setOnClickListener(v -> dialog.cancel());
        dialog.setOnCancelListener(d -> {
            if (pd.settled) return;
            pd.settled = true;
            if (current == pd) current = null;
            if (onCancel != null) onCancel.run();
        });
        current = pd;
        dialog.show();
        pd.input.requestFocus();
        return pd;
    }

    /** Fecha o dialogo PIN por decisao de quem trata (sucesso):
     *  sem cancelamento nem aviso externo. */
    public void close(State pd) {
        if (pd == null || pd.settled) return;
        pd.settled = true;
        if (current == pd) current = null;
        if (pd.dialog != null) pd.dialog.dismiss();
    }

    /** Fecha o dialogo PIN por fora (trancar/onPause/esconder):
     *  avisa quem o abriu para libertar reivindicacoes. */
    public void dismiss() {
        State pd = current;
        current = null;
        if (pd == null || pd.settled) return;
        pd.settled = true;
        pd.externallyDismissed = true;
        if (pd.dialog != null && pd.dialog.isShowing()) {
            pd.dialog.dismiss();
        }
        if (pd.onExternalDismiss != null) {
            pd.onExternalDismiss.run();
        }
    }

    public void setError(State pd,
                                   CharSequence text) {
        if (pd == null || pd.wait == null) return;
        pd.wait.setText(text);
        pd.wait.setVisibility(text != null && text.length() > 0
                ? View.VISIBLE : View.GONE);
    }

    /** A verificar/desencriptar: progresso visivel, campos e
     *  botoes desactivados e dialogo nao cancelavel (voltar/
     *  tocar fora nao interrompe a verificacao a meio). */
    public void setBusy(State pd, boolean busy,
                                  int busyLabelRes,
                                  int idleLabelRes) {
        if (pd == null) return;
        pd.progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        pd.input.setEnabled(!busy);
        if (pd.newPin != null) pd.newPin.setEnabled(!busy);
        pd.confirm.setEnabled(!busy);
        pd.confirmButton.setEnabled(!busy);
        pd.cancelButton.setEnabled(!busy);
        pd.confirmButton.setAlpha(busy ? 0.5f : 1f);
        pd.cancelButton.setAlpha(busy ? 0.5f : 1f);
        pd.confirmButton.setText(busy
                ? busyLabelRes : idleLabelRes);
        if (pd.dialog != null) pd.dialog.setCancelable(!busy);
    }

    /** Erro no dialogo com o campo outra vez activo (ou
     *  desactivado se entrou em espera pelo bloqueio). */
    public void failed(State pd, int idleLabelRes,
                                 CharSequence error,
                                 long lockMs) {
        setBusy(pd, false, 0, idleLabelRes);
        pd.input.setText("");
        if (pd.newPin != null) pd.newPin.setText("");
        pd.confirm.setText("");
        setError(pd, error);
        if (lockMs > 0) {
            pd.input.setEnabled(false);
            if (pd.newPin != null) pd.newPin.setEnabled(false);
            pd.confirm.setEnabled(false);
            pd.confirmButton.setEnabled(false);
            pd.confirmButton.setAlpha(0.5f);
        } else {
            pd.input.requestFocus();
        }
    }
}
