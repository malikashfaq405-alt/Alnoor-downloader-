package com.alnoor.downloader;

import android.graphics.Bitmap;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;

/** Repackaging with the phone's own codecs: no re-encoding. GPL-3.0. */
final class Media {

    /** Copies the video track of one file and the audio track of another (or the same) into an MP4. */
    static void toMp4(File video, File audio, File out) throws IOException {
        MediaExtractor[] source = new MediaExtractor[2];
        MediaMuxer muxer = null;
        boolean started = false;
        try {
            muxer = new MediaMuxer(out.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int[] target = {-1, -1};
            File[] files = {video, audio};
            String[] kind = {"video/", "audio/"};
            for (int i = 0; i < 2; i++) {
                if (files[i] == null) continue;
                MediaExtractor e = new MediaExtractor();
                e.setDataSource(files[i].getPath());
                for (int t = 0; t < e.getTrackCount(); t++) {
                    MediaFormat f = e.getTrackFormat(t);
                    if (f.getString(MediaFormat.KEY_MIME).startsWith(kind[i])) {
                        e.selectTrack(t);
                        target[i] = muxer.addTrack(f);
                        source[i] = e;
                        break;
                    }
                }
                if (source[i] == null) e.release();
            }
            if (video != null && source[0] == null) throw new IOException("No video track");
            if (video == null && source[1] == null) throw new IOException("This file has no audio track");
            muxer.start();
            started = true;
            long first = Long.MAX_VALUE;
            for (MediaExtractor e : source) {
                if (e != null && e.getSampleTime() >= 0) first = Math.min(first, e.getSampleTime());
            }
            ByteBuffer buffer = ByteBuffer.allocate(4 * 1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (true) {
                // Take whichever track is behind so the file is interleaved.
                int pick = -1;
                for (int i = 0; i < 2; i++) {
                    if (source[i] == null || source[i].getSampleTime() < 0) continue;
                    if (pick < 0 || source[i].getSampleTime() < source[pick].getSampleTime()) pick = i;
                }
                if (pick < 0) break;
                MediaExtractor e = source[pick];
                int size = e.readSampleData(buffer, 0);
                if (size < 0) break;
                boolean key = (e.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0;
                info.set(0, size, Math.max(0, e.getSampleTime() - first),
                        key ? MediaCodec.BUFFER_FLAG_SYNC_FRAME : 0);
                muxer.writeSampleData(target[pick], buffer, info);
                e.advance();
            }
            muxer.stop();
            started = false;
        } catch (RuntimeException e) {
            throw new IOException("This format cannot be converted on this phone");
        } finally {
            for (MediaExtractor e : source) if (e != null) e.release();
            if (muxer != null) {
                try {
                    if (started) muxer.stop();
                } catch (RuntimeException ignored) {
                }
                muxer.release();
            }
        }
    }

    static void thumbnail(File media, File out) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(media.getPath());
            Bitmap frame = r.getFrameAtTime(1000000);
            if (frame == null) return;
            Bitmap small = Bitmap.createScaledBitmap(frame, 320,
                    Math.max(1, 320 * frame.getHeight() / frame.getWidth()), true);
            FileOutputStream o = new FileOutputStream(out);
            small.compress(Bitmap.CompressFormat.JPEG, 80, o);
            o.close();
        } catch (Exception ignored) {
        } finally {
            try {
                r.release();
            } catch (Exception ignored) {
            }
        }
    }
}
