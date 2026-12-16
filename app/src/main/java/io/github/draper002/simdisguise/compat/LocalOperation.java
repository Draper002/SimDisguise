package io.github.draper002.simdisguise.compat;

import io.github.draper002.simdisguise.LocalRequest;
import io.github.draper002.simdisguise.CarrierChoice;
import java.util.Locale;

/**
 * Single request inside the already paired local debugging session.
 * This is not an exported Android component. No daemon, socket, or interactive input.
 */
public final class LocalOperation {
    private LocalOperation() {}

    public static void main(String[] args) {
        String status = "ERROR";
        try {
            if (android.os.Process.myUid() != 2000 || (args.length != 4 && args.length != 5)) {
                throw new SecurityException("Wrong caller");
            }
            int subId = Integer.parseInt(args[1]);
            LocalRequest.validate(args[0], subId, args[2], args[3]);
            int preset = args.length == 5 ? Integer.parseInt(args[4]) : 0;
            CarrierChoice.resolve(args[0], args[2], preset);
            String result = "apply".equals(args[0])
                    ? CarrierConfigBridge.applyTransient(subId, args[2], args[3], preset)
                    : CarrierConfigBridge.clearTransient(subId, args[2], args[3]);
            status = result.contains("no carrier config reload") ? "PENDING" : "OK";
        } catch (Exception failure) {
            // Never emit the command, telephony identifiers or the system log.
            String reason = String.valueOf(failure.getMessage()).toLowerCase(Locale.ROOT);
            if (reason.contains("numeric changed")) status = "CHANGED";
            else if (reason.contains("display ")) status = "DISPLAY";
            else if (reason.contains("reload") || reason.contains("timed out")) status = "TIMEOUT";
            else if (failure instanceof SecurityException || reason.contains("permission")
                    || reason.contains("securityexception")) status = "DENIED";
        }
        System.out.println("SIMDISGUISE/1 " + status);
        System.out.flush();
    }
}
