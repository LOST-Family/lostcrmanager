package webserver.api;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import datautil.DBManager;
import datawrapper.Clan;
import datawrapper.Player;
import datawrapper.User;
import lostcrmanager.Bot;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import webserver.api.dto.ClanDTO;
import webserver.api.dto.PlayerDTO;
import webserver.api.dto.UserDTO;

/**
 * REST API Server (ported from lostmanager) Clan-specific endpoints removed.
 */
public class RestApiServer {

	private static final int WATCHDOG_INTERVAL_SECONDS = 60;
	private static final int WATCHDOG_MAX_FAILURES = 3;

	private HttpServer server;
	private ExecutorService executor;
	private ScheduledExecutorService watchdog;
	private int watchdogFailures = 0;
	private final int port;
	private final ObjectMapper objectMapper;
	private final String apiToken;

	public RestApiServer(int port) {
		this.port = port;
		this.objectMapper = new ObjectMapper();
		this.apiToken = System.getenv("REST_API_TOKEN");

		if (this.apiToken == null || this.apiToken.isEmpty()) {
			System.err.println(
					"WARNUNG: REST_API_TOKEN ist nicht gesetzt. Die REST-API weist deshalb jede Anfrage ab (401).");
		}
	}

	public void start() throws IOException {
		startServer();
		startWatchdog();
	}

	private synchronized void startServer() throws IOException {
		server = HttpServer.create(new InetSocketAddress(bindAdresse(), port), 0);
		System.out.println("Lausche auf " + bindAdresse().getHostAddress() + ":" + port);

		// Register API endpoints
		// More specific paths should be registered before more general ones
		server.createContext("/api/manage/", new ManagementApiHandler(apiToken));
		server.createContext("/api/clans/", new ClanSpecificHandler());
		server.createContext("/api/clans", new ClansHandler());
		server.createContext("/api/players/", new PlayerHandler());
		server.createContext("/api/users/", new UserHandler());
		server.createContext("/api/coleaders", new ColeadersHandler());
		server.createContext("/api/health", new HealthHandler());

		executor = Executors.newFixedThreadPool(10);
		server.setExecutor(executor);
		server.start();

		System.out.println("REST API Server started on port " + port);
	}

	public void stop() {
		if (watchdog != null) {
			watchdog.shutdownNow();
			watchdog = null;
		}
		stopServer();
	}

	private synchronized void stopServer() {
		if (server != null) {
			server.stop(0);
			server = null;
			System.out.println("REST API Server stopped");
		}
		if (executor != null) {
			// Auch festhängende Worker-Threads beenden, damit ein Neustart
			// mit einem frischen Thread-Pool startet
			executor.shutdownNow();
			executor = null;
		}
	}

	/**
	 * Prüft jede Minute per HTTP-Selbsttest, ob die API noch antwortet.
	 * Nach mehreren Fehlschlägen in Folge (z.B. alle Worker-Threads blockiert)
	 * wird der HTTP-Server automatisch neu gestartet.
	 */
	private void startWatchdog() {
		if (watchdog != null) {
			return;
		}
		watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread t = new Thread(r, "RestApiWatchdog");
			t.setDaemon(true);
			return t;
		});
		watchdog.scheduleAtFixedRate(this::checkHealth, WATCHDOG_INTERVAL_SECONDS, WATCHDOG_INTERVAL_SECONDS,
				TimeUnit.SECONDS);
		System.out.println("REST API Watchdog gestartet (Prüfung alle " + WATCHDOG_INTERVAL_SECONDS + "s)");
	}

	private void checkHealth() {
		boolean healthy = false;
		try {
			HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
			HttpRequest request = HttpRequest.newBuilder()
					.uri(URI.create("http://127.0.0.1:" + port + "/api/health"))
					.timeout(Duration.ofSeconds(10))
					.GET().build();
			HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
			healthy = response.statusCode() == 200;
		} catch (final Exception e) {
			// Timeout oder Verbindungsfehler -> ungesund
		}

		if (healthy) {
			watchdogFailures = 0;
			return;
		}

		watchdogFailures++;
		System.err.println("REST API Health-Check fehlgeschlagen (" + watchdogFailures + "/" + WATCHDOG_MAX_FAILURES
				+ ") auf Port " + port);

		if (watchdogFailures >= WATCHDOG_MAX_FAILURES) {
			watchdogFailures = 0;
			System.err.println("REST API antwortet nicht mehr - starte HTTP-Server automatisch neu...");
			try {
				stopServer();
				startServer();
				System.err.println("REST API Server erfolgreich neu gestartet auf Port " + port);
			} catch (final Exception e) {
				System.err.println("Automatischer Neustart der REST API fehlgeschlagen: " + e.getMessage()
						+ " - nächster Versuch beim nächsten fehlgeschlagenen Health-Check.");
			}
		}
	}

	/**
	 * Handler for GET /api/health - no auth, used by the watchdog and external
	 * monitoring (e.g. the linking bot) to check if the API is responsive.
	 */
	private class HealthHandler implements HttpHandler {
		@Override
		public void handle(HttpExchange exchange) throws IOException {
			if (!"GET".equals(exchange.getRequestMethod())) {
				sendResponse(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
				return;
			}
			sendJsonResponse(exchange, 200, "{\"status\":\"ok\"}");
		}
	}

	/**
	 * Handler for GET /api/players/{tag}
	 */
	private class PlayerHandler implements HttpHandler {
		@Override
		public void handle(HttpExchange exchange) throws IOException {
			if ("OPTIONS".equals(exchange.getRequestMethod())) {
				addCorsHeaders(exchange);
				exchange.sendResponseHeaders(204, -1);
				return;
			}

			if (!"GET".equals(exchange.getRequestMethod())) {
				sendResponse(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
				return;
			}

			// Validate API token
			if (!validateApiToken(exchange)) {
				sendResponse(exchange, 401, "{\"error\":\"Unauthorized - Invalid or missing API token\"}");
				return;
			}

			try {
				String path = exchange.getRequestURI().getPath();
				String[] parts = path.split("/");

				if (parts.length < 4) {
					sendResponse(exchange, 400, "{\"error\":\"Invalid path format. Expected /api/players/{tag}\"}");
					return;
				}

				String playerTag = parts[3];

				Player player = new Player(playerTag);

				if (!player.IsLinked()) {
					sendResponse(exchange, 404, "{\"error\":\"Player not found\"}");
					return;
				}

				PlayerDTO playerDTO = new PlayerDTO(player);
				String json = objectMapper.writeValueAsString(playerDTO);
				sendJsonResponse(exchange, 200, json);

			} catch (Exception e) {
				handleException(exchange, "PlayerHandler", e);
			}
		}
	}

	/**
	 * Ein einzelner API-Abruf, dessen Scheitern (Wartung, 404 eines gelöschten
	 * Kontos, 429) nur diesen Wert kostet statt die ganze Antwort.
	 */
	static <T> T oderNull(java.util.function.Supplier<T> abruf) {
		try {
			return abruf.get();
		} catch (RuntimeException e) {
			System.err.println("API-Abruf gescheitert: " + e);
			return null;
		}
	}

	/**
	 * Handler for GET /api/users/{userId}
	 */
	/** Discord-IDs sind Snowflakes: reine Ziffern, heute 17 bis 19 Stellen (mit Luft: 15 bis 20). */
	static boolean istDiscordId(String id) {
		return id != null && id.matches("[0-9]{15,20}");
	}

	private class UserHandler implements HttpHandler {
		@Override
		public void handle(HttpExchange exchange) throws IOException {
			if ("OPTIONS".equals(exchange.getRequestMethod())) {
				addCorsHeaders(exchange);
				exchange.sendResponseHeaders(204, -1);
				return;
			}

			if (!"GET".equals(exchange.getRequestMethod())) {
				sendResponse(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
				return;
			}

			if (!validateApiToken(exchange)) {
				sendResponse(exchange, 401, "{\"error\":\"Unauthorized - Invalid or missing API token\"}");
				return;
			}

			try {
				String path = exchange.getRequestURI().getPath();
				String[] parts = path.split("/");

				if (parts.length < 4) {
					sendResponse(exchange, 400, "{\"error\":\"Invalid path format. Expected /api/users/{userId}\"}");
					return;
				}

				String userId = parts[3];

				// Nur echte Discord-IDs: user.isAdmin() legt für jede unbekannte ID eine
				// Zeile in users an (im LOST Manager hinterließ eine Abfrage nach "abc"
				// so einen Eintrag, an dem der Namensabgleich danach scheiterte).
				if (!istDiscordId(userId)) {
					sendResponse(exchange, 404, "{\"error\":\"User not found or has no linked accounts\"}");
					return;
				}

				User user = new User(userId);

				java.util.ArrayList<Player> linkedPlayers = user.getAllLinkedAccounts();
				if ((linkedPlayers == null || linkedPlayers.isEmpty()) && !user.isAdmin()) {
					sendResponse(exchange, 404, "{\"error\":\"User not found or has no linked accounts\"}");
					return;
				}

				UserDTO userDTO = new UserDTO(user);
				String json = objectMapper.writeValueAsString(userDTO);
				sendJsonResponse(exchange, 200, json);

			} catch (Exception e) {
				handleException(exchange, "UserHandler", e);
			}
		}
	}

	/**
	 * Handle exceptions from handlers, suppressing connection reset errors
	 */
	private void handleException(HttpExchange exchange, String handlerName, Exception e) {
		boolean isClientDisconnect = false;
		if (e instanceof IOException) {
			String msg = e.getMessage();
			if (msg != null && (msg.contains("Connection reset") || msg.contains("Broken pipe")
					|| msg.contains("insufficient bytes written"))) {
				isClientDisconnect = true;
			}
		}

		if (isClientDisconnect) {
			// Ignorieren, um Log-Spam zu vermeiden (Passiert, wenn der Client die Anfrage abbricht)
			// System.out.println("Client disconnected in " + handlerName + ": " + e.getMessage());
		} else {
			System.err.println("Error in " + handlerName + ": " + String.valueOf(e));
			try {
				sendResponse(exchange, 500, "{\"error\":\"Internal Server Error\"}");
			} catch (IOException ignore) {
				// Failed to send error response
			}
		}
	}

	private boolean validateApiToken(HttpExchange exchange) {
		return util.ApiToken.erlaubt(apiToken, exchange.getRequestHeaders().getFirst("Authorization"),
				exchange.getRequestHeaders().getFirst("X-API-Token"));
	}

	private void sendResponse(HttpExchange exchange, int statusCode, String response) throws IOException {
		byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
		addCorsHeaders(exchange);
		exchange.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
		exchange.sendResponseHeaders(statusCode, bytes.length);
		try (OutputStream os = exchange.getResponseBody()) {
			os.write(bytes);
		}
	}

	private void sendJsonResponse(HttpExchange exchange, int statusCode, String json) throws IOException {
		byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
		addCorsHeaders(exchange);
		exchange.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
		exchange.sendResponseHeaders(statusCode, bytes.length);
		try (OutputStream os = exchange.getResponseBody()) {
			os.write(bytes);
		}
	}

	private void addCorsHeaders(HttpExchange exchange) {
		exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
		exchange.getResponseHeaders().add("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
		exchange.getResponseHeaders().add("Access-Control-Allow-Headers", "Content-Type, Authorization, X-API-Token");
	}

	/**
	 * Handler for clan-specific endpoints:
	 * - GET /api/clans/{tag} - clan info
	 * - GET /api/clans/{tag}/members - clan members (DB only)
	 */
	private class ClanSpecificHandler implements HttpHandler {
		@Override
		public void handle(HttpExchange exchange) throws IOException {
			if ("OPTIONS".equals(exchange.getRequestMethod())) {
				addCorsHeaders(exchange);
				exchange.sendResponseHeaders(204, -1);
				return;
			}

			if (!"GET".equals(exchange.getRequestMethod())) {
				sendResponse(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
				return;
			}

			// Validate API token
			if (!validateApiToken(exchange)) {
				sendResponse(exchange, 401, "{\"error\":\"Unauthorized - Invalid or missing API token\"}");
				return;
			}

			try {
				String path = exchange.getRequestURI().getPath();
				String[] parts = path.split("/");

				if (parts.length < 4) {
					sendResponse(exchange, 400, "{\"error\":\"Invalid path format\"}");
					return;
				}

				String clanTag = parts[3];

				// Validate clan exists (DB only)
				Clan clan = new Clan(clanTag);
				if (!clan.ExistsDB()) {
					sendResponse(exchange, 404, "{\"error\":\"Clan not found\"}");
					return;
				}

				// Route based on sub-path
				if (parts.length >= 5) {
					String subPath = parts[4];
					if ("members".equals(subPath)) {
						handleClanMembers(exchange, clan);
					} else {
						sendResponse(exchange, 404, "{\"error\":\"Unknown endpoint\"}");
					}
				} else {
					// Return clan info (DB only)
					ClanDTO clanDTO = new ClanDTO(clan);
					String json = objectMapper.writeValueAsString(clanDTO);
					sendJsonResponse(exchange, 200, json);
				}

			} catch (Exception e) {
				handleException(exchange, "ClanSpecificHandler", e);
			}
		}

		private void handleClanMembers(HttpExchange exchange, Clan clan) throws Exception {
			ArrayList<Player> members = clan.getPlayersDB();

			if (members == null) {
				sendJsonResponse(exchange, 200, "[]");
				return;
			}

			List<PlayerDTO> playerDTOs = new ArrayList<>();
			for (Player player : members) {
				try {
					playerDTOs.add(new PlayerDTO(player));
				} catch (Exception e) {
					System.err.println("Error processing player " + player.getTag() + ": " + e.getMessage());
				}
			}

			String json = objectMapper.writeValueAsString(playerDTOs);
			sendJsonResponse(exchange, 200, json);
		}
	}

	/**
	 * Handler for GET /api/clans Returns all available clans
	 */
	private class ClansHandler implements HttpHandler {
		@Override
		public void handle(HttpExchange exchange) throws IOException {
			if ("OPTIONS".equals(exchange.getRequestMethod())) {
				addCorsHeaders(exchange);
				exchange.sendResponseHeaders(204, -1);
				return;
			}

			if (!"GET".equals(exchange.getRequestMethod())) {
				sendResponse(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
				return;
			}

			// Validate API token
			if (!validateApiToken(exchange)) {
				sendResponse(exchange, 401, "{\"error\":\"Unauthorized - Invalid or missing API token\"}");
				return;
			}

			try {
				// Get all clan tags from database
				ArrayList<String> clanTags = DBManager.getAllClans();

				// Convert to DTOs
				List<ClanDTO> clans = new ArrayList<>();
				for (String tag : clanTags) {
					try {
						Clan clan = new Clan(tag);
						clans.add(new ClanDTO(clan));
					} catch (Exception e) {
						System.err.println("Error processing clan " + tag + ": " + e.getMessage());
					}
				}

				String json = objectMapper.writeValueAsString(clans);
				sendJsonResponse(exchange, 200, json);

			} catch (Exception e) {
				handleException(exchange, "ClansHandler", e);
			}
		}
	}

	/**
	 * Handler for GET /api/coleaders
	 * Returns a list of Discord users who are Leader or Co-Leader in a registered
	 * clan,
	 * along with their highest level linked account that is currently in a clan.
	 */
	private class ColeadersHandler implements HttpHandler {
		@SuppressWarnings("null")
		@Override
		public void handle(HttpExchange exchange) throws IOException {
			if ("OPTIONS".equals(exchange.getRequestMethod())) {
				addCorsHeaders(exchange);
				exchange.sendResponseHeaders(204, -1);
				return;
			}

			if (!"GET".equals(exchange.getRequestMethod())) {
				sendResponse(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
				return;
			}

			if (!validateApiToken(exchange)) {
				sendResponse(exchange, 401, "{\"error\":\"Unauthorized - Invalid or missing API token\"}");
				return;
			}

			try {
				Guild guild = Bot.getJda().getGuildById(Bot.guild_id);
				if (guild == null) {
					sendResponse(exchange, 500, "{\"error\":\"Guild not found\"}");
					return;
				}

				ArrayList<String> allClans = DBManager.getAllClans();
				Set<String> targetRoleIds = new HashSet<>();

				// Collect all leader and coleader role IDs
				for (String clantag : allClans) {
					Clan clan = new Clan(clantag);
					String leaderRole = clan.getRoleID(Clan.Role.LEADER);
					String coleaderRole = clan.getRoleID(Clan.Role.COLEADER);
					if (leaderRole != null)
						targetRoleIds.add(leaderRole);
					if (coleaderRole != null)
						targetRoleIds.add(coleaderRole);
				}

				Set<Member> distinctMembers = new HashSet<>();
				for (String roleId : targetRoleIds) {
					Role role = guild.getRoleById(roleId);
					if (role != null) {
						distinctMembers.addAll(guild.getMembersWithRoles(role));
					}
				}

				List<Map<String, Object>> resultList = new ArrayList<>();

				for (Member member : distinctMembers) {
					String userId = member.getId();
					User user = new User(userId);
					ArrayList<Player> linkedAccounts = user.getAllLinkedAccounts();

					if (linkedAccounts == null || linkedAccounts.isEmpty()) {
						continue;
					}

					Player bestAccount = null;
					int maxLevel = -1;

					// Filter: must be in a clan (getClanDB() != null) and find highest level
					for (Player p : linkedAccounts) {
						// Only consider accounts that are actually in a clan (per DB)
						if (p.getClanDB() != null) {
							Integer level = oderNull(p::getExpLevelAPI);
							if (level != null && level > maxLevel) {
								maxLevel = level;
								bestAccount = p;
							}
						}
					}

					if (bestAccount != null) {
						Map<String, Object> entry = new HashMap<>();
						entry.put("userId", userId);
						entry.put("highestAccountTag", bestAccount.getTag());
						String name = oderNull(bestAccount::getNameAPI);
						entry.put("highestAccountName", name != null ? name : bestAccount.getNameDB());

						resultList.add(entry);
					}
				}

				String json = objectMapper.writeValueAsString(resultList);
				sendJsonResponse(exchange, 200, json);

			} catch (Exception e) {
				handleException(exchange, "ColeadersHandler", e);
			}
		}
	}

	/**
	 * Adresse, an die die HTTP-Server dieses Bots binden. Vorgabe ist die Schleife
	 * (127.0.0.1): alle Nutzer (Website-Backend, Caddy, Wache, andere Bots) fragen
	 * dort. Ohne Adresse band der Server an alle Schnittstellen und war im Heimnetz
	 * und ueber die globale IPv6-Adresse erreichbar. CRMANAGER_API_BIND=0.0.0.0 stellt das
	 * alte Verhalten wieder her.
	 */
	public static InetAddress bindAdresse() throws java.net.UnknownHostException {
		final String bind = System.getenv("CRMANAGER_API_BIND");
		return bind == null || bind.isBlank() ? InetAddress.getLoopbackAddress() : InetAddress.getByName(bind.trim());
	}
}
