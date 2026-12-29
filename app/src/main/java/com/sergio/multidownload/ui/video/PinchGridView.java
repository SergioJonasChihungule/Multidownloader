package com.sergio.multidownload.ui.video;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.GridView;

/** Grelha que muda de colunas com dois dedos, sem perder o sitio
 *  onde se estava. */
public final class PinchGridView extends GridView {

    interface Listener {
        /** steps: colunas a mais (dedos a juntar) ou a menos. */
        void onPinch(int steps, int position, int centerY);
    }

    private final PinchSteps steps;
    private Listener listener;
    private boolean pinching;
    /** O video entre os dedos quando a pinca comecou. */
    private int position;
    private int centerY;
    private ViewTreeObserver.OnPreDrawListener placing;

    public PinchGridView(Context context, AttributeSet attrs) {
        super(context, attrs);
        steps = new PinchSteps(48 * getResources()
                .getDisplayMetrics().density);
    }

    void setPinchListener(Listener listener) { this.listener = listener; }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) pinching = false;
        if (action == MotionEvent.ACTION_POINTER_DOWN && !pinching) {
            // O primeiro dedo ja rolava ou carregava num video.
            MotionEvent cancel = MotionEvent.obtain(event);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
            begin(event);
        }
        if (!pinching) return super.dispatchTouchEvent(event);
        if (action == MotionEvent.ACTION_POINTER_DOWN
                || action == MotionEvent.ACTION_POINTER_UP) {
            // Os dois dedos que contam podem ter mudado.
            int lifted = action == MotionEvent.ACTION_POINTER_UP
                    ? event.getActionIndex() : -1;
            if (event.getPointerCount() - (lifted < 0 ? 0 : 1) >= 2) {
                steps.start(span(event, lifted));
            }
        } else if (action == MotionEvent.ACTION_MOVE
                && event.getPointerCount() >= 2) {
            int change = steps.move(span(event, -1));
            if (change != 0 && listener != null) {
                listener.onPinch(change, position, centerY);
            }
        }
        return true;
    }

    private void begin(MotionEvent event) {
        pinching = true;
        int x = Math.round((event.getX(0) + event.getX(1)) / 2);
        centerY = Math.round((event.getY(0) + event.getY(1)) / 2);
        position = pointToPosition(x, centerY);
        if (position == INVALID_POSITION) {
            position = getFirstVisiblePosition();
            View first = getChildAt(0);
            if (first != null) centerY = middle(first);
        }
    }

    /** Entre os dois primeiros dedos que continuam no ecra. */
    private static float span(MotionEvent event, int lifted) {
        int a = lifted == 0 ? 1 : 0;
        int b = lifted == a + 1 ? a + 2 : a + 1;
        return (float) Math.hypot(event.getX(a) - event.getX(b),
                event.getY(a) - event.getY(b));
    }

    // ------------------------------------------------------ lugar

    /** Logo depois de a lista mudar, o GridView guarda o sitio onde
     *  estava e ignora o pedido; so este outro metodo o corrige. */
    @Override
    public void setSelection(int item) {
        setSelectionFromTop(item, 0);
        super.setSelection(item);
    }

    /** Pelo menos uma parte do video a vista? */
    boolean holds(int item) {
        return getChildAt(item - getFirstVisiblePosition()) != null;
    }

    /** O video todo a vista? */
    boolean shows(int item) {
        View child = getChildAt(item - getFirstVisiblePosition());
        return child != null && child.getTop() >= 0
                && child.getBottom() <= getHeight();
    }

    /** Meio, na vertical, de um video que esta no ecra; senao o meio
     *  da grelha. */
    int centerOf(int item) {
        View child = getChildAt(item - getFirstVisiblePosition());
        return child == null ? getHeight() / 2 : middle(child);
    }

    /** Deixa o video a essa altura quando a grelha se redesenhar. As
     *  linhas ainda vao mudar de tamanho: so depois se acerta. */
    void place(int item, int center) {
        if (item < 0 || item >= getCount()) return;
        cancelPlacing();
        setSelection(item);
        placing = () -> {
            cancelPlacing();
            View child = getChildAt(item - getFirstVisiblePosition());
            if (child != null) scrollListBy(middle(child) - center);
            return true;
        };
        getViewTreeObserver().addOnPreDrawListener(placing);
    }

    private void cancelPlacing() {
        if (placing == null) return;
        getViewTreeObserver().removeOnPreDrawListener(placing);
        placing = null;
    }

    private static int middle(View child) {
        return (child.getTop() + child.getBottom()) / 2;
    }
}
