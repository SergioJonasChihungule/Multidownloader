package com.sergio.multidownload.ui.music;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.widget.ListView;

/** Lista que muda de ordem arrastando a pega a direita. */
public final class DragListView extends ListView {
    private static final int HANDLE_DP = 52;

    public interface Listener {
        /** Durante o arrasto: so trocar no ecra. */
        void onDrag(int from, int to);
        /** Largou: a troca vale. */
        void onDrop(int from, int to);
    }

    private Listener listener;
    private int start = INVALID_POSITION;
    private int current = INVALID_POSITION;
    private float lastY;

    // Junto as pontas, a lista rola enquanto o dedo la estiver.
    private final Runnable edgeScroll = new Runnable() {
        @Override
        public void run() {
            if (!isDragging()) return;
            float edge = 56 * getResources()
                    .getDisplayMetrics().density;
            int step = (int) (edge / 7);
            if (lastY < edge) {
                scrollListBy(-step);
                follow();
            } else if (lastY > getHeight() - edge) {
                scrollListBy(step);
                follow();
            }
            postOnAnimation(this);
        }
    };

    public DragListView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public void setListener(Listener listener) { this.listener = listener; }

    public boolean isDragging() { return start != INVALID_POSITION; }

    public int draggedPosition() { return current; }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                && event.getX() > getWidth() - HANDLE_DP
                        * getResources().getDisplayMetrics().density) {
            int position = pointToPosition(getWidth() / 2,
                    (int) event.getY());
            if (position != INVALID_POSITION) {
                start = position;
                current = position;
                lastY = event.getY();
                postOnAnimation(edgeScroll);
                invalidateViews();
                return true;
            }
        }
        return super.onInterceptTouchEvent(event);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isDragging()) return super.onTouchEvent(event);
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_MOVE) {
            lastY = event.getY();
            follow();
        } else if (action == MotionEvent.ACTION_UP
                || action == MotionEvent.ACTION_CANCEL) {
            int from = start;
            int to = current;
            start = INVALID_POSITION;
            current = INVALID_POSITION;
            removeCallbacks(edgeScroll);
            if (listener != null) listener.onDrop(from, to);
            invalidateViews();
        }
        return true;
    }

    private void follow() {
        int over = pointToPosition(getWidth() / 2, (int)
                Math.max(1, Math.min(getHeight() - 1, lastY)));
        if (over == INVALID_POSITION || over == current) return;
        int from = current;
        current = over;
        if (listener != null) listener.onDrag(from, over);
    }
}
