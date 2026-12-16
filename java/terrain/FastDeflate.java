package horizon.terrain;

import java.io.OutputStream;
import java.util.concurrent.atomic.LongAdder;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/** Keep the ordinary zlib stream and its JDK-owned native deflater. */
public final class FastDeflate extends DeflaterOutputStream {
    static final LongAdder streams = new LongAdder();

    public FastDeflate(OutputStream stream) {
        super(stream);
        def.setLevel(Deflater.BEST_SPEED);
        streams.increment();
    }
}
