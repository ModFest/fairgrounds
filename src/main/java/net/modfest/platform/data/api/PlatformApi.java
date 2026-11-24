package net.modfest.platform.data.api;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.net.HttpHeaders;
import com.google.gson.JsonElement;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Decoder;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.Encoder;
import com.mojang.serialization.JsonOps;
import net.minecraft.util.Util;
import net.modfest.Constants;
import net.modfest.config.PlatformConfig;
import net.modfest.platform.JsonBodyHandler;
import net.modfest.platform.data.BoothData;
import net.modfest.platform.data.SubmissionData;
import net.modfest.platform.data.UserData;
import net.modfest.util.Exceptions;
import org.jspecify.annotations.Nullable;

import javax.net.ssl.SSLHandshakeException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.ProtocolException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

import static net.modfest.platform.data.PlatformDataManager.LOGGER;

public final class PlatformApi {
	private static final String GET_USERS = "users";
	private static final String GET_SUBMISSIONS = "event/{eventId}/submissions";
	private static final String PATCH_BOOTH = "event/{eventId}/booth/{subId}";

	private static final Duration CONNECT_TIMEOUT = Duration.of(5, ChronoUnit.SECONDS);
	private static final Duration READ_TIMEOUT = Duration.of(5, ChronoUnit.SECONDS);
	private static final HttpClient CLIENT = HttpClient.newBuilder()
		.connectTimeout(CONNECT_TIMEOUT)
		.executor(Util.backgroundExecutor())
		.build();

	private final Cache<String, String> hashes = CacheBuilder.newBuilder()
		.expireAfterAccess(Duration.ofMinutes(15))
		.initialCapacity(2)
		.build();

	private final PlatformConfig config;
	private final URI platformUri;

	public PlatformApi(PlatformConfig config) {
		this.platformUri = URI.create(config.platformUrl());
		this.config = config;
	}

	public CompletableFuture<Optional<List<UserData>>> getUsers() {
		return connect(
			PlatformRequest.<List<UserData>>simpleBuilder()
				.method("GET")
				.endpoint(GET_USERS)
				.decoder(UserData.LIST_CODEC)
				.buildCacheable(this)
		);
	}

	public CompletableFuture<Optional<List<SubmissionData>>> getSubmissions() {
		return connect(
			PlatformRequest.<List<SubmissionData>>simpleBuilder()
				.method("GET")
				.endpoint(GET_SUBMISSIONS)
				.endpointChunk("eventId", config.eventId())
				.decoder(SubmissionData.LIST_CODEC)
				.buildCacheable(this)
		);
	}

	/// @return The new submission data or an error with an exception
	public CompletableFuture<SubmissionData> patchBoothData(String user, String submissionId, BoothData boothData) {
		return connect(
			PlatformRequest.<SubmissionData, BoothData>builder()
				.method("PATCH")
				.endpoint(PATCH_BOOTH)
				.endpointChunk("eventId", config.eventId())
				.endpointChunk("subId", submissionId)
				.withUser(user)
				.withBody(boothData, BoothData.CODEC)
				.decoder(SubmissionData.CODEC)
				.build()
		);
	}

	// I was originally going to use ETag but the platform doesn't implement it, and the current setup would require some work to properly implement it - Luna
	/// @return The data decoded from the request response or empty if the server response's hash matches the cached one (only on GET requests)
	private <T extends @Nullable Object, B extends @Nullable Object> CompletableFuture<T> connect(PlatformRequest<T, B> request) {
		URI uri = platformUri.resolve(request.endpoint());
		HttpRequest.Builder requestBuilder = HttpRequest.newBuilder().timeout(READ_TIMEOUT);

		requestBuilder.setHeader("Mf-Event-Token", config.platformToken());
		if (request.hasUser()) {
			requestBuilder.setHeader("Mf-Event-Target-User", request.user());
		}

		try {
			requestBuilder.uri(uri);
		} catch (IllegalArgumentException e) {
			return CompletableFuture.failedFuture(new ApiConnectionException("Scheme for " + uri + " is not supported", e));
		}

		try {
			requestBuilder.method(request.method(), createBodyPublisher(request.body(), request.encoder()));
			if (request.hasBody()) {
				requestBuilder.header(HttpHeaders.CONTENT_TYPE, "application/json; charset=utf-8");
			}
		} catch (IllegalArgumentException e) {
			return CompletableFuture.failedFuture(new ApiConnectionException("The " + request.body() + " method is invalid or restricted", e));
		} catch (CodecEncodeException e) {
			return CompletableFuture.failedFuture(new ApiConnectionException("Failed to encode data for request", e));
		}

		LOGGER.debug("Opening {} connection to {}", request.method(), uri);

		return CLIENT.sendAsync(requestBuilder.build(), new JsonBodyHandler()).thenCompose(response -> {
			JsonElement bodyElement = response.body();

			int status = response.statusCode();
			if (status >= 400) {
				var cause = new ApiConnectionException("The API returned with status code " + status);

				if (!bodyElement.isJsonObject()) {
					return CompletableFuture.failedStage(new ApiConnectionException(bodyElement.toString(), cause));
				}

				JsonElement error = bodyElement.getAsJsonObject().get("data");
				String errorMessage = String.valueOf(error != null ? error : bodyElement);
				return CompletableFuture.failedStage(new ApiConnectionException(errorMessage, cause));
			}

			DataResult<T> decoded = request.decoder().parse(JsonOps.INSTANCE, bodyElement);
			if (decoded.isError()) {
				return CompletableFuture.failedStage(new ApiConnectionException(
					"Failed to decode response data",
					new CodecDecodeException(decoded.error().orElseThrow().message())
				));
			}

			return CompletableFuture.completedStage(decoded.getOrThrow());
		}).exceptionallyCompose(throwable -> {
			throwable = Exceptions.cleanup(throwable.getCause());

			return CompletableFuture.failedStage(
				switch (throwable) {
					case IllegalArgumentException _ -> new ApiConnectionException("Invalid request construct", throwable);
					case HttpTimeoutException _ -> new ApiConnectionException("Timed out while connecting to the API", throwable);
					case ConnectException _, SSLHandshakeException _, ProtocolException _ -> new ApiConnectionException("Failed to initiate connection to the API", throwable);
					case InterruptedException _ -> new ApiConnectionException("Interrupted while connecting to the API", throwable);
					case IOException _ -> new ApiConnectionException("IO error while connecting to the API", throwable);
					case ExecutionException _ -> new ApiConnectionException("Failed to process response from the API", throwable);
					case ApiConnectionException apiException -> apiException;
					default -> new ApiConnectionException("Unknown error while connecting to the API", throwable);
				}
			);
		});
	}

	private <T extends @Nullable Object> BodyPublisher createBodyPublisher(T data, @Nullable Encoder<T> encoder) throws CodecEncodeException {
		if (encoder == null) return BodyPublishers.noBody();

		DataResult<JsonElement> encoded = encoder.encodeStart(JsonOps.INSTANCE, data);
		JsonElement body = encoded.getOrThrow(CodecEncodeException::new);

		return BodyPublishers.ofString(body.toString());
	}

	<A extends @Nullable Object> Decoder<Optional<A>> cacheable(String endpoint, Decoder<A> decoder) {
		return new Decoder<>() {
			@Override
			public <T> DataResult<Pair<Optional<A>, T>> decode(DynamicOps<T> ops, T input) {
				// Using hashes isn't ideal since it does the entire data fetch and download, but I couldn't use ETag
				// This is mostly to avoid constantly reprocessing and swapping the data in the data manager
				String hash = Constants.SHA_512.hashString(input.toString(), StandardCharsets.UTF_8).toString();
				String cachedHash = hashes.getIfPresent(endpoint);
				if (hash.equals(cachedHash)) return DataResult.success(Pair.of(Optional.empty(), input));

				hashes.put(endpoint, hash);

				return decoder.decode(ops, input).map(pair -> Pair.of(Optional.ofNullable(pair.getFirst()), pair.getSecond()));
			}
		};
	}
}
