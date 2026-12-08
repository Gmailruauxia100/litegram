package com.exteragram.messenger.badges;

import com.exteragram.messenger.api.dto.BadgeDTO;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;

final class ProfileBadgeIndex {
    private static final ByteBuffer records = load(R.raw.extera_badges);
    private static final ByteBuffer channels = load(R.raw.extera_plugin_channels);

    private static ByteBuffer load(int resource) {
        try (InputStream input = ApplicationLoader.applicationContext.getResources().openRawResource(resource)) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int count;
            while ((count = input.read(chunk)) != -1) bytes.write(chunk, 0, count);
            return ByteBuffer.wrap(bytes.toByteArray());
        } catch (Exception e) {
            FileLog.e(e);
            return ByteBuffer.allocate(0);
        }
    }

    private static int offset(long peer) {
        int low = 0, high = records.limit() / 20 - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            long id = records.getLong(mid * 20);
            if (id == peer) return mid * 20;
            if (id < peer) low = mid + 1;
            else high = mid - 1;
        }
        return -1;
    }

    static long document(long peer) {
        int position = offset(peer);
        return position < 0 ? 0 : records.getLong(position + 8);
    }

    static int number(long peer) {
        int position = offset(peer);
        return position < 0 ? -1 : records.getInt(position + 16);
    }

    static boolean trusted(long id) {
        for (int i = 0; i < channels.limit(); i += 8) {
            if (channels.getLong(i) == id) return true;
        }
        return false;
    }

    static BadgeDTO badge(long peer) {
        if (peer < 0 && trusted(-peer)) {
            return new BadgeDTO(5452008215409629764L, LocaleController.getString(R.string.ExteraPluginChannelBadge));
        }
        long value = document(peer);
        if (value == 0) return null;
        return new BadgeDTO(Math.abs(value), LocaleController.getString(value < 0
                ? R.string.ExteraDeveloperBadge : R.string.ExteraSupporterBadge));
    }
}
