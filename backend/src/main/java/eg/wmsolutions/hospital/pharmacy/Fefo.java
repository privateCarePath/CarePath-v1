package eg.wmsolutions.hospital.pharmacy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** First expiry, first out: take units from batches in the order given (earliest expiry first). */
public final class Fefo {
    public record Lot(UUID batchId, int available) {
    }

    public record Take(UUID batchId, int quantity) {
    }

    private Fefo() {
    }

    /** The takes that make up {@code wanted}, or null when the lots together hold fewer units. */
    public static List<Take> allocate(List<Lot> lots, int wanted) {
        int total = lots.stream().mapToInt(Lot::available).sum();
        if (wanted < 0 || wanted > total) {
            return null;
        }
        List<Take> out = new ArrayList<>();
        int left = wanted;
        for (Lot l : lots) {
            if (left == 0) {
                break;
            }
            int n = Math.min(left, l.available());
            if (n > 0) {
                out.add(new Take(l.batchId(), n));
                left -= n;
            }
        }
        return out;
    }
}
