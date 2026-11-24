package net.modfest.platform.data.api;

public class ApiConnectionException extends Exception {
	public ApiConnectionException(String message) {
		super(message);
	}

	public ApiConnectionException(String message, Throwable cause) {
		super(message, cause);
	}
}
