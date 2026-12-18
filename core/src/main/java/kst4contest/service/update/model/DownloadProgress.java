package kst4contest.service.update.model;

import java.util.Objects;

/** Bytes received so far and the announced total of a running package download. */
public class DownloadProgress {

    private final long received;
    private final long total;

    public DownloadProgress(long received, long total) {
        this.received = received;
        this.total = total;
    }

    public long received() {
        return received;
    }

    public long total() {
        return total;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof DownloadProgress)) {
            return false;
        }
        DownloadProgress other = (DownloadProgress) o;
        return received == other.received && total == other.total;
    }

    @Override
    public int hashCode() {
        return Objects.hash(received, total);
    }

    @Override
    public String toString() {
        return "DownloadProgress[" + received + "/" + total + "]";
    }
}
