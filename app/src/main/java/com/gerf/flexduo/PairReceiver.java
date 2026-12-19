package com.gerf.flexduo;

import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

/** Gets the pairing code typed into the power helper notification. */
public class PairReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Bundle r = RemoteInput.getResultsFromIntent(intent);
        CharSequence code = r == null ? null : r.getCharSequence(PowerHelper.REPLY_KEY);
        if (code != null) PowerHelper.pair(context, code.toString());
    }
}
