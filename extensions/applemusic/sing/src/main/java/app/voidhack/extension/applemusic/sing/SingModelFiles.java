package app.voidhack.extension.applemusic.sing;

import ca.saboor.discs.audio.mix.VocalModel;
import java.io.File;

final class SingModelFiles {
    static final String MODEL_NAME = VocalModel.FILE;
    static final long MODEL_BYTES = VocalModel.MODEL_BYTES;

    private SingModelFiles() {}

    static File directory(File base) {
        return base == null ? null : new File(base, "voidhack-sing");
    }

    static boolean hasInstalledModel(File base) {
        File directory = directory(base);
        return directory != null && hasExpectedSize(new File(directory, MODEL_NAME));
    }

    static boolean hasExpectedSize(File model) {
        return model.isFile() && model.length() == MODEL_BYTES;
    }
}
