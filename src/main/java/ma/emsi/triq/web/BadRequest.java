package ma.emsi.triq.web;

/** An error with a message for the person using the page. */
final class BadRequest extends RuntimeException {

    final int status;

    BadRequest(String message) {
        this(400, message);
    }

    BadRequest(int status, String message) {
        super(message);
        this.status = status;
    }
}
