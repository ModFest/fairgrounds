package net.modfest.platform;

import com.google.gson.JsonParser;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Decoder;
import com.mojang.serialization.JsonOps;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

public class CodecBodyHandler<T> implements HttpResponse.BodyHandler<DataResult<T>> {
	private final Decoder<T> decoder;
	private final HttpResponse.BodyHandler<InputStream> inner = HttpResponse.BodyHandlers.ofInputStream();

	public CodecBodyHandler(Decoder<T> decoder) {
		this.decoder = decoder;
	}

	@Override
	public HttpResponse.BodySubscriber<DataResult<T>> apply(HttpResponse.ResponseInfo responseInfo) {
		return new Subscriber(inner.apply(responseInfo));
	}

	private class Subscriber implements HttpResponse.BodySubscriber<DataResult<T>> {
		private final HttpResponse.BodySubscriber<InputStream> inner;

		private Subscriber(HttpResponse.BodySubscriber<InputStream> inner) {
			this.inner = inner;
		}

		@Override
		public CompletionStage<DataResult<T>> getBody() {
			return inner.getBody().thenApply(stream -> decoder.parse(JsonOps.INSTANCE, JsonParser.parseReader(new InputStreamReader(stream))));
		}

		@Override
		public void onSubscribe(Flow.Subscription subscription) {
			inner.onSubscribe(subscription);
		}

		@Override
		public void onNext(List<ByteBuffer> item) {
			inner.onNext(item);
		}

		@Override
		public void onError(Throwable throwable) {
			inner.onError(throwable);
		}

		@Override
		public void onComplete() {
			inner.onComplete();
		}
	}
}
