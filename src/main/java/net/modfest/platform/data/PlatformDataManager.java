package net.modfest.platform.data;

import com.google.common.hash.HashFunction;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.util.Util;
import net.modfest.Constants;
import net.modfest.buffer.HashingByteBuf;
import net.modfest.config.PlatformConfig;
import net.modfest.platform.data.api.PlatformApi;
import net.modfest.util.DefaultedMap;
import net.modfest.util.SimpleDefaultedMap;
import org.apache.commons.lang3.concurrent.BasicThreadFactory;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static net.modfest.Constants.Platform.SUBMISSIONS_CACHE_FILE;
import static net.modfest.Constants.Platform.USERS_CACHE_FILE;

public class PlatformDataManager {
	public static final Logger LOGGER = LoggerFactory.getLogger("Fairgrounds Platform Data");

	private static final ScheduledExecutorService EXECUTOR;

	private static final HashFunction HASH_FUNCTION = Constants.SHA_512;
	private static final int HASH_BYTES = HASH_FUNCTION.bits() >> 3;
	private static final byte[] EMPTY_HASH = new byte[HASH_BYTES];
	private static final Cache<?, ?> NO_CACHE = new Cache<>(EMPTY_HASH, Map.of());

	private final Object lock = new Object();
	private final PlatformConfig config;
	private final PlatformApi api;

	private volatile boolean reading = false;
	private volatile boolean saving = false;
	private byte[] usersHash = new byte[0];
	private byte[] submissionsHash = new byte[0];
	// note: this only contain users that have a minecraft account linked, some may be missing
	// if we need to have uses that doesn't have an account just add a usersById map
	private Map<UUID, UserData> users = new HashMap<>();
	private Map<String, SubmissionData> submissions = new HashMap<>();

	private @Nullable ScheduledFuture<?> updater;

	public PlatformDataManager(PlatformConfig config) {
		this.config = config;
		this.api = new PlatformApi(config);
	}

	public CompletableFuture<PlatformDataManager> start() {
		// Don't fetch platform data when no token is configured
		if (config.platformToken().isEmpty()) {
			return CompletableFuture.completedFuture(this);
		}

		return stopUpdater(false)
			.thenCompose(PlatformDataManager::loadCache)
			.thenApply(_ -> {
				try {
					updater = EXECUTOR.scheduleAtFixedRate(() -> {
						try {
							updateData();
						} catch (Error e) {
							LOGGER.error("Failed to update platform data, Java error, not attempting to recover", e);
							// We do not want to catch Java errors, rethrow it and let the task fail
							throw e;
						} catch (Throwable e) {
							LOGGER.error("Failed to update platform data, uncaught exception", e);
						}
					}, 0, config.fetchPeriodMinutes(), TimeUnit.MINUTES);
				} catch (Exception e) {
					LOGGER.error("Unexpected error while starting platform updater", e);
				}
				return this;
			});
	}

	public CompletableFuture<PlatformDataManager> save() {
		// Don't save platform data when no token is configured
		if (config.platformToken().isEmpty()) {
			return CompletableFuture.completedFuture(this);
		}

		return CompletableFuture.supplyAsync(() -> {
			LOGGER.info("Saving platform data");

			if (reading) {
				LOGGER.warn("Tried to save the platform cache while reading it, aborting save");
				return this;
			}

			try {
				this.saving = true;
				saveUserDataCache();
				saveSubmissionCache();
			} catch (Exception e) {
				LOGGER.error("Unexpected error while saving platform data", e);
			} finally {
				this.saving = false;
			}

			return this;
		}, Util.backgroundExecutor());
	}

	public CompletableFuture<PlatformDataManager> stopUpdater(boolean interrupt) {
		final ScheduledFuture<?> updater = this.updater;
		this.updater = null;

		if (updater == null) return CompletableFuture.completedFuture(this);

		return CompletableFuture.supplyAsync(() -> {
			try {
				updater.cancel(interrupt);
				if (!interrupt && updater.getDelay(TimeUnit.NANOSECONDS) <= 0) {
					try {
						// 5 seconds for each fetch + 1 extra second for processing and stuff
						updater.get(11, TimeUnit.SECONDS);
					} catch (ExecutionException | InterruptedException _) {
					} catch (TimeoutException _) {
						LOGGER.warn("Updater thread took too long to stop, interrupting it.");
						updater.cancel(true);
					}
				}
			} catch (Exception e) {
				LOGGER.error("Unexpected error while stopping platform updater", e);
			}

			return this;
		}, Util.backgroundExecutor());
	}

	public Map<UUID, UserData> getUsers() {
		synchronized (lock) {
			return this.users;
		}
	}

	public @Nullable UserData getUser(UUID uuid) {
		synchronized (lock) {
			return users.get(uuid);
		}
	}

	public Map<String, SubmissionData> getSubmissions() {
		synchronized (lock) {
			return submissions;
		}
	}

	public @Nullable SubmissionData getSubmission(String name) {
		synchronized (lock) {
			return submissions.get(name);
		}
	}

	public void updateSubmission(SubmissionData submission) {
		synchronized (lock) {
			SubmissionData old = this.submissions.get(submission.id());
			if (old == null) {
				LOGGER.error("Tried to update data for {} but could not find it in the map", submission.id());
				return;
			}

			if (submission == old) return;

			submission.authorAccounts().clear();
			submission.authorAccounts().addAll(old.authorAccounts());
			this.submissions.put(submission.id(), submission);
		}
	}

	public PlatformApi api() {
		return api;
	}

	private CompletableFuture<PlatformDataManager> loadCache() {
		return CompletableFuture.supplyAsync(() -> {
			if (saving) {
				LOGGER.warn("Tried reading cache while saving it, aborting read");
				return this;
			}

			try {
				this.reading = true;
				Cache<UUID, UserData> users = readUserDataCache();
				Cache<String, SubmissionData> submissions = readSubmissionCache();

				processData(users.data(), submissions.data(), () -> {
					this.usersHash = users.hash();
					this.submissionsHash = submissions.hash();
				});
			} catch (Exception e) {
				LOGGER.error("Unexpected error while reading platform cache", e);
			} finally {
				this.reading = false;
			}

			return this;
		}, Util.backgroundExecutor());
	}

	private Cache<UUID, UserData> readUserDataCache() {
		File file = USERS_CACHE_FILE.toFile();
		if (!file.exists()) return noCache();

		try (FileInputStream fileStream = new FileInputStream(file)) {
			// Skip if the file is empty
			if (fileStream.getChannel().size() == 0) return noCache();

			HashingByteBuf hasher = createHashingBuf(fileStream.getChannel());
			FriendlyByteBuf byteBuf = new FriendlyByteBuf(hasher);

			if (byteBuf.readLong() != UserData.MAGIC) {
				LOGGER.warn("User data cache file is invalid");
				return noCache();
			}

			byte[] hash = new byte[(hasher.hashBits() >> 3)];
			byteBuf.readBytes(hash);
			hasher.resetHasher();

			// Stream codecs are in binary, so we can use them to make the
			// code for saving and writing the cache file easier to work with
			Map<UUID, UserData> users = UserData.MAP_STREAM_CODEC.decode(byteBuf);

			byte[] calculatedHash = hasher.hash().asBytes();
			if (!Arrays.equals(hash, calculatedHash)) {
				LOGGER.error("User cache hash mismatch");
				return noCache();
			}

			return new Cache<>(hash, users);
		} catch (FileNotFoundException _) {
		} catch (IOException e) {
			LOGGER.warn("Failed to read the user data cache", e);
		} catch (Exception e) {
			LOGGER.error("Unexpected error whilst reading user data cache file", e);
		}

		return noCache();
	}

	private Cache<String, SubmissionData> readSubmissionCache() {
		File file = SUBMISSIONS_CACHE_FILE.toFile();
		if (!file.exists()) return noCache();

		try (FileInputStream fileStream = new FileInputStream(file)) {
			// Skip if the file is empty
			if (fileStream.getChannel().size() == 0) return noCache();

			HashingByteBuf hasher = createHashingBuf(fileStream.getChannel());
			FriendlyByteBuf byteBuf = new FriendlyByteBuf(hasher);

			long magic = byteBuf.readLong();
			if (magic != SubmissionData.MAGIC) {
				LOGGER.warn("Submission cache file is invalid");
				return noCache();
			}

			byte[] hash = new byte[(hasher.hashBits() >> 3)];
			byteBuf.readBytes(hash);
			hasher.resetHasher();

			// Stream codecs are in binary, so we can use them to make the
			// code for saving and writing the cache file easier to work with
			Map<String, SubmissionData> submissions = SubmissionData.MAP_STREAM_CODEC.decode(byteBuf);

			byte[] calculatedHash = hasher.hash().asBytes();
			if (!Arrays.equals(hash, calculatedHash)) {
				LOGGER.error("Submission cache hash mismatch");
				return noCache();
			}

			return new Cache<>(hash, submissions);
		} catch (FileNotFoundException _) {
		} catch (IOException e) {
			LOGGER.warn("Failed to read the submission cache", e);
		} catch (Exception e) {
			LOGGER.error("Unexpected error whilst reading submission cache file", e);
		}

		return noCache();
	}

	private void saveUserDataCache() {
		final Map<UUID, UserData> users;
		synchronized (lock) {
			users = this.users;
		}

		// Skip saving if there is no data to save
		if (users.isEmpty()) return;

		File file = USERS_CACHE_FILE.toFile();
		if (!file.exists()) {
			//noinspection ResultOfMethodCallIgnored
			file.getParentFile().mkdirs();
		}

		try (FileOutputStream fileStream = new FileOutputStream(file)) {
			HashingByteBuf hasher = createHashingBuf();
			FriendlyByteBuf byteBuf = new FriendlyByteBuf(hasher);

			byteBuf.writeLong(UserData.MAGIC);
			byteBuf.writeBytes(new byte[hasher.hashBits() >> 3]);
			hasher.resetHasher();

			UserData.MAP_STREAM_CODEC.encode(byteBuf, users);

			byte[] hash = hasher.hash().asBytes();
			if (Arrays.equals(hash, usersHash)) {
				LOGGER.debug("Skipping user data save as contents are identical");
				return;
			}

			// Move back to the hash position and write it
			hasher.resetHasher();
			byteBuf.markWriterIndex();
			byteBuf.writerIndex(Long.SIZE >> 3);
			byteBuf.writeBytes(hash);
			byteBuf.resetWriterIndex();

			byteBuf.getBytes(0, fileStream, byteBuf.readableBytes());
		} catch (FileNotFoundException e) {
			LOGGER.error("Could not create or open the user data cache file for saving", e);
		} catch (IOException e) {
			LOGGER.warn("Failed to read the user data cache", e);
		} catch (Exception e) {
			LOGGER.error("Unexpected error whilst saving user data cache file", e);
		}
	}

	private void saveSubmissionCache() {
		final Map<String, SubmissionData> submissions;
		synchronized (lock) {
			submissions = this.submissions;
		}

		// Skip saving if there is no data to save
		if (submissions.isEmpty()) return;

		File file = SUBMISSIONS_CACHE_FILE.toFile();
		if (!file.exists()) {
			//noinspection ResultOfMethodCallIgnored
			file.getParentFile().mkdirs();
		}

		try (FileOutputStream fileStream = new FileOutputStream(file)) {
			HashingByteBuf hasher = createHashingBuf();
			FriendlyByteBuf byteBuf = new FriendlyByteBuf(hasher);

			byteBuf.writeLong(SubmissionData.MAGIC);
			byteBuf.writeBytes(new byte[hasher.hashBits() >> 3]);
			hasher.resetHasher();

			SubmissionData.MAP_STREAM_CODEC.encode(byteBuf, submissions);

			byte[] hash = hasher.hash().asBytes();
			if (Arrays.equals(hash, submissionsHash)) {
				LOGGER.debug("Skipping submission save as contents are identical");
				return;
			}

			// Move back to the hash position and write it
			hasher.resetHasher();
			byteBuf.markWriterIndex();
			byteBuf.writerIndex(Long.SIZE >> 3);
			byteBuf.writeBytes(hash);
			byteBuf.resetWriterIndex();

			byteBuf.getBytes(0, fileStream, byteBuf.readableBytes());
		} catch (FileNotFoundException e) {
			LOGGER.error("Could not create or open the submission cache file for saving", e);
		} catch (IOException e) {
			LOGGER.warn("Failed to read the submission cache", e);
		} catch (Exception e) {
			LOGGER.error("Unexpected error whilst saving submission cache file", e);
		}
	}

	// TODO: make both fetches independent of each other, so a failed fetch doesn't fail both
	// TODO: implement retries (maybe)
	private void updateData() {
		final Map<UUID, UserData> currentUsers;
		final Map<String, SubmissionData> currentSubmissions;

		synchronized (lock) {
			currentUsers = this.users;
			currentSubmissions = this.submissions;
		}

		var usersRequest = api.getUsers().thenApply(response -> response.map(userData -> {
			Map<UUID, UserData> users = new HashMap<>();
			for (UserData user : userData) {
				for (UUID uuid : user.minecraftAccounts()) {
					users.put(uuid, user);
				}
			}

			// return a pair of maps if we need to include users without minecraft accounts
			// pair (by mc uuid, by platform id)
			return users;
		}));

		var submissionsRequest = api.getSubmissions().thenApply(response -> response.map(submissionData -> {
			Map<String, SubmissionData> submissions = new HashMap<>();
			for (SubmissionData submission : submissionData) {
				submissions.put(submission.id(), submission);
			}

			return submissions;
		}));

		try {
			CompletableFuture.allOf(usersRequest, submissionsRequest).get();
		} catch (InterruptedException e) {
			usersRequest.cancel(true);
			submissionsRequest.cancel(true);
			return;
		} catch (ExecutionException | CancellationException _) {}

		boolean changed = false;
		Map<UUID, UserData> users;
		if (usersRequest.isCompletedExceptionally()) {
			LOGGER.error("Failed to fetch user data", usersRequest.exceptionNow());
			users = currentUsers;
		} else {
			Optional<Map<UUID, UserData>> response = usersRequest.resultNow();
			users = response.orElse(currentUsers);
			changed |= response.isPresent();
		}

		Map<String, SubmissionData> submissions;
		if (submissionsRequest.isCompletedExceptionally()) {
			LOGGER.error("Failed to fetch submission data", submissionsRequest.exceptionNow());
			submissions = currentSubmissions;
		} else {
			Optional<Map<String, SubmissionData>> response = submissionsRequest.resultNow();
			submissions = submissionsRequest.resultNow().orElse(currentSubmissions);
			changed |= response.isPresent();
		}

		// nothing changed, skip processing
		if (!changed) return;

		this.processData(users, submissions);
	}

	private void processData(Map<UUID, UserData> users, Map<String, SubmissionData> submissions) {
		this.processData(users, submissions, () -> {});
	}

	private void processData(Map<UUID, UserData> users, Map<String, SubmissionData> submissions, Runnable completion) {
		users = new HashMap<>(users);
		submissions = new HashMap<>(submissions);

		Map<String, UserData> userById = new HashMap<>();
		for (UserData user : users.values()) {
			userById.put(user.id(), user);
		}

		DefaultedMap<UserData, List<SubmissionData>> userSubmissions = SimpleDefaultedMap.openHashMap(_ -> new ArrayList<>());
		DefaultedMap<SubmissionData, List<UUID>> submissionAuthors = SimpleDefaultedMap.openHashMap(_ -> new ArrayList<>());
		for (SubmissionData submission : submissions.values()) {
			for (String author : submission.authors()) {
				UserData user = userById.get(author);
				// skip if the user doesn't have a minecraft account linked
				if (user == null) continue;

				userSubmissions.getValue(user).add(submission);

				for (UUID account : user.minecraftAccounts()) {
					submissionAuthors.getValue(submission).add(account);
				}
			}
		}

		if (Thread.interrupted()) return;

		// Synchronize the map update to avoid concurrency issues
		synchronized (lock) {
			userSubmissions.forEach((user, submissionList) -> {
				user.submissions().clear();
				user.submissions().addAll(submissionList);
			});
			submissionAuthors.forEach((submission, userList) -> {
				submission.authorAccounts().clear();
				submission.authorAccounts().addAll(userList);
			});

			this.users = users;
			this.submissions = submissions;

			completion.run();
		}
	}

	private HashingByteBuf createHashingBuf() {
		return new HashingByteBuf(Constants.SHA_512, Unpooled.buffer());
	}

	private HashingByteBuf createHashingBuf(FileChannel channel) throws IOException {
		MappedByteBuffer byteBuffer = channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size());

		return new HashingByteBuf(HASH_FUNCTION, Unpooled.wrappedBuffer(byteBuffer));
	}

	@SuppressWarnings("unchecked")
	private static <K, V> Cache<K, V> noCache() {
		return (Cache<K, V>) NO_CACHE;
	}

	static {
		var executor = (ScheduledThreadPoolExecutor) Executors.newScheduledThreadPool(1,
			BasicThreadFactory.builder()
				.namingPattern("Platform Data Updater %d")
				.daemon()
				.uncaughtExceptionHandler((thread, e) -> LOGGER.error("{} crashed with an unhandled exception", thread.getName(), e))
				.build()
		);
		executor.setRemoveOnCancelPolicy(true);
		EXECUTOR = Executors.unconfigurableScheduledExecutorService(executor);
	}

	private record Cache<K, V>(byte[] hash, Map<K, V> data) {}
}
