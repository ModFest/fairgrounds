package net.modfest.platform.data.api;

import com.mojang.serialization.Decoder;
import com.mojang.serialization.Encoder;
import net.modfest.util.StringTemplate;
import org.jetbrains.annotations.Contract;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public record PlatformRequest<T extends @Nullable Object, B extends @Nullable Object>(
	String method,
	String endpoint,
	@Nullable String user,
	B body,
	@Nullable Encoder<B> encoder,
	Decoder<T> decoder
) {
	public boolean hasUser() {
		return user != null;
	}

	public boolean hasBody() {
		return encoder != null;
	}

	public static <T extends @Nullable Object, B extends @Nullable Object> Builder<T, B> builder() {
		return new Builder<>();
	}

	public static <T extends @Nullable Object> Builder<T, Void> simpleBuilder() {
		return new Builder<>();
	}

	public static class Builder<T extends @Nullable Object, B extends @Nullable Object> {
		private final Map<String, String> endpointChunks = new HashMap<>();

		private @Nullable String method;
		private @Nullable String endpoint;
		private @Nullable String user = null;
		private @Nullable B body = null;
		private @Nullable Encoder<B> encoder = null;
		private @Nullable Decoder<T> decoder;

		private Builder() {}

		public Builder<T, B> method(String method) {
			Objects.requireNonNull(method, "The method must not be null");
			this.method = method;
			return this;
		}

		public Builder<T, B> endpoint(String endpoint) {
			Objects.requireNonNull(endpoint, "The endpoint must not be null");
			this.endpoint = endpoint;
			return this;
		}

		public Builder<T, B> endpointChunk(String key, String value) {
			Objects.requireNonNull(key, "The chunk key must not be null");
			Objects.requireNonNull(value, "The chunk value must not be null");
			this.endpointChunks.put(key, value);
			return this;
		}

		public Builder<T, B> withUser(@Nullable String user) {
			this.user = user;
			return this;
		}

		@Contract("!null, null -> fail")
		public Builder<T, B> withBody(B body, @Nullable Encoder<B> encoder) {
			if (body != null) Objects.requireNonNull(encoder, "The encoder must be set for the body");
			this.body = body;
			this.encoder = encoder;
			return this;
		}

		public Builder<T, B> decoder(Decoder<T> decoder) {
			Objects.requireNonNull(endpoint, "The decoder must not be null");
			this.decoder = decoder;
			return this;
		}

		public PlatformRequest<T, B> build() {
			Objects.requireNonNull(method, "The request method must be set");
			Objects.requireNonNull(endpoint, "The request endpoint must be set");
			Objects.requireNonNull(decoder, "The request decoder must be set");

			if (body != null) {
				Objects.requireNonNull(decoder, "The request must have an encoder for the body");
			}

			return new PlatformRequest<>(method.toUpperCase(), StringTemplate.format(endpoint, endpointChunks), user, body, encoder, decoder);
		}

		/// Builds a request that checks the response cache, since the response is passed to Optional.
		/// A decoding that returns null should be avoided or remapped.
		// If we really need this with a nullable response we can add a new class, but it's not worth doing it right now - Luna
		public PlatformRequest<Optional<T>, B> buildCacheable(PlatformApi api) {
			Objects.requireNonNull(method, "The request method must be set");
			Objects.requireNonNull(endpoint, "The request endpoint must be set");
			Objects.requireNonNull(decoder, "The request decoder must be set");

			if (body != null) {
				Objects.requireNonNull(decoder, "The request must have an encoder for the body");
			}

			String finalEndpoint = StringTemplate.format(endpoint, endpointChunks);
			Decoder<Optional<T>> decoderWithCache = api.cacheable(finalEndpoint, decoder);
			return new PlatformRequest<>(method.toUpperCase(), finalEndpoint, user, body, encoder, decoderWithCache);
		}
	}
}
