package net.modfest.util;

import java.util.concurrent.CompletionException;

public class Exceptions {
	public static Throwable cleanup(Throwable throwable) {
		if (throwable instanceof CompletionException && throwable.getCause() != null) {
			return throwable.getCause();
		}

		return throwable;
	}
}
