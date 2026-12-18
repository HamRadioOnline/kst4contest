package kst4contest.service.update;

import kst4contest.service.update.UpdateDownloadPolicy.PolicyViolation;
import kst4contest.service.update.model.UpdateError;

import java.io.IOException;

/** An update HTTP request failed; carries the category the UI reports. */
public class UpdateHttpException extends IOException {

    private final UpdateError error;
    private final PolicyViolation violation;

    public UpdateHttpException(UpdateError error, String message) {
        this(error, null, message, null);
    }

    public UpdateHttpException(UpdateError error, String message, Throwable cause) {
        this(error, null, message, cause);
    }

    public UpdateHttpException(UpdateError error, PolicyViolation violation, String message) {
        this(error, violation, message, null);
    }

    private UpdateHttpException(UpdateError error, PolicyViolation violation, String message, Throwable cause) {
        super(message, cause);
        this.error = error;
        this.violation = violation;
    }

    public UpdateError error() {
        return error;
    }

    /** The violated rule when {@link #error()} is {@link UpdateError#POLICY}, otherwise {@code null}. */
    public PolicyViolation violation() {
        return violation;
    }
}
