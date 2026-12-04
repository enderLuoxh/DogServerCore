package cn.dogserver.qqofficial;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpRequest.Builder;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.WebSocket.Listener;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadPoolExecutor.AbortPolicy;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

public class OfficialGateway implements AutoCloseable {
   private final String app;
   private final String secret;
   private final int intents;
   private final Consumer<JsonObject> dispatch;
   private final Consumer<String> status;
   private final ScheduledThreadPoolExecutor loop = new ScheduledThreadPoolExecutor(1, var0 -> {
      Thread var1x = new Thread(var0, "DogCore-QQOfficial-Gateway");
      var1x.setDaemon(true);
      return var1x;
   });
   private final ThreadPoolExecutor business = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(128), var0 -> {
      Thread var1x = new Thread(var0, "DogCore-QQOfficial-Business");
      var1x.setDaemon(true);
      return var1x;
   }, new AbortPolicy());
   private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8L)).build();
   private volatile boolean closed;
   private volatile WebSocket socket;
   private volatile String state = "stopped";
   private volatile String token;
   private String session;
   private volatile long tokenUntil;
   private Long sequence;
   private int failures;
   private volatile int generation;
   private final AtomicLong heartbeatsSent = new AtomicLong();
   private final AtomicLong heartbeatsAck = new AtomicLong();
   private ScheduledFuture<?> heartbeat;
   private boolean awaitingAck;
   private final ConcurrentHashMap<String, OfficialGateway.SelfMember> selfMembers = new ConcurrentHashMap<>();
   private long outageStarted;
   private long lastHeartbeatAckNanos;

   public String diagnostics() {
      return this.state + "; heartbeats=" + this.heartbeatsSent.get() + "; acknowledgements=" + this.heartbeatsAck.get();
   }

   public OfficialGateway(String var1, String var2, int var3, Consumer<JsonObject> var4, Consumer<String> var5) {
      if (var1 != null && var1.matches("[0-9]+") && var2 != null && !var2.isBlank()) {
         this.app = var1;
         this.secret = var2;
         this.intents = var3;
         this.dispatch = var4;
         this.status = var5;
         this.loop.setRemoveOnCancelPolicy(true);
      } else {
         throw new IllegalArgumentException("AppID and Secret required");
      }
   }

   public void start() {
      this.submit(this::connect);
   }

   public String state() {
      return this.state;
   }

   private void submit(Runnable var1) {
      if (!this.closed) {
         try {
            this.loop.execute(() -> {
               if (!this.closed) {
                  var1.run();
               }
            });
         } catch (RejectedExecutionException var3) {
         }
      }
   }

   private JsonObject request(String var1, JsonObject var2) throws Exception {
      URI var3 = URI.create(var1.startsWith("https://") ? var1 : "https://api.bot.qq.com" + var1);
      Builder var4 = HttpRequest.newBuilder(var3).timeout(Duration.ofSeconds(10L)).header("Content-Type", "application/json");
      if (var2 == null) {
         var4.header("Authorization", "QQBot " + this.token).GET();
      } else {
         var4.POST(BodyPublishers.ofString(var2.toString()));
      }

      HttpResponse var5 = this.http.send(var4.build(), BodyHandlers.ofString());
      if (var5.statusCode() != 200) {
         throw new OfficialGateway.ApiFailure("official request", var5.statusCode(), null);
      } else if (((String)var5.body()).length() > 262144) {
         throw new IllegalStateException("Oversized official response");
      } else {
         JsonObject var6 = JsonParser.parseString((String)var5.body()).getAsJsonObject();
         if (var6.has("code") && var6.get("code").getAsInt() != 0) {
            throw new OfficialGateway.ApiFailure("official request", var5.statusCode(), var6.get("code").getAsInt());
         } else {
            return var6;
         }
      }
   }

   private synchronized String accessToken() throws Exception {
      if (this.token == null || System.currentTimeMillis() > this.tokenUntil) {
         JsonObject var1 = new JsonObject();
         var1.addProperty("appId", this.app);
         var1.addProperty("clientSecret", this.secret);
         JsonObject var2 = this.request("https://api.bot.qq.com/app/getAppAccessToken", var1);
         this.token = var2.get("access_token").getAsString();
         this.tokenUntil = System.currentTimeMillis() + Math.max(1L, var2.get("expires_in").getAsLong() - 45L) * 1000L;
      }

      return this.token;
   }

   public String selfMember(String var1) {
      OfficialGateway.SelfMember var2 = this.selfMembers.get(var1);
      long var3 = System.currentTimeMillis();
      if (var2 != null && var2.expires > var3) {
         return var2.id;
      }

      if (this.selfMembers.size() >= 256 && !this.selfMembers.containsKey(var1)) {
         return "";
      }

      try {
         JsonObject var5 = this.groupState(var1);
         String var6 = var5.has("member_openid") ? var5.get("member_openid").getAsString() : "";
         if (!var6.matches("[A-Za-z0-9_-]{1,128}")) {
            var6 = "";
         }

         this.selfMembers.put(var1, new OfficialGateway.SelfMember(var6, var3 + 300000L));
         return var6;
      } catch (Exception var7) {
         if (var7 instanceof InterruptedException) {
            Thread.currentThread().interrupt();
         }

         this.selfMembers.put(var1, new OfficialGateway.SelfMember("", var3 + 60000L));
         return "";
      }
   }

   public JsonObject groupState(String var1) throws Exception {
      if (!var1.matches("[A-Za-z0-9_-]{1,128}")) {
         throw new IllegalArgumentException("Invalid group ID");
      }

      this.accessToken();
      return this.request("/v2/groups/" + var1 + "/bot_state", null);
   }

   public void reply(boolean var1, String var2, String var3, boolean var4, String var5) throws Exception {
      if (this.closed) {
         throw new IllegalStateException("Gateway stopped");
      }

      if (var2 != null && var2.matches("[A-Za-z0-9_-]{1,128}") && var3 != null && !var3.isBlank()) {
         String var6 = this.accessToken();
         JsonObject var7 = new JsonObject();
         var7.addProperty("msg_type", 0);
         var7.addProperty("content", var5.length() > 4000 ? var5.substring(0, 4000) : var5);
         var7.addProperty(var4 ? "event_id" : "msg_id", var3);
         var7.addProperty("msg_seq", 1);
         HttpRequest var8 = HttpRequest.newBuilder(URI.create("https://api.bot.qq.com/v2/" + (var1 ? "groups/" : "users/") + var2 + "/messages"))
            .timeout(Duration.ofSeconds(10L))
            .header("Authorization", "QQBot " + var6)
            .header("Content-Type", "application/json")
            .POST(BodyPublishers.ofString(var7.toString()))
            .build();
         HttpResponse var9 = this.http.send(var8, BodyHandlers.ofString());
         if (var9.statusCode() != 200) {
            throw new OfficialGateway.ApiFailure("official reply", var9.statusCode(), null);
         }

         JsonObject var10 = JsonParser.parseString((String)var9.body()).getAsJsonObject();
         if (var10.has("code") && var10.get("code").getAsInt() != 0) {
            throw new OfficialGateway.ApiFailure("official reply", var9.statusCode(), var10.get("code").getAsInt());
         }

         if (!var10.has("id")) {
            throw new IllegalStateException("Official reply was not acknowledged");
         }
      } else {
         throw new IllegalArgumentException("Reply context required");
      }
   }

   private void connect() {
      this.lastHeartbeatAckNanos = 0L;
      if (!this.closed) {
         this.state = "connecting";
         int var1 = ++this.generation;

         try {
            this.accessToken();
            String var2 = this.request("/gateway", null).get("url").getAsString();
            URI var3 = URI.create(var2);
            String var4 = var3.getHost();
            if (!"wss".equals(var3.getScheme()) || var4 == null || !var4.endsWith(".qq.com") && !var4.equals("qq.com")) {
               throw new IllegalStateException("Unexpected gateway address");
            }

            this.socket = this.http
               .newWebSocketBuilder()
               .connectTimeout(Duration.ofSeconds(10L))
               .buildAsync(var3, new OfficialGateway.Receiver(var1))
               .get(12L, TimeUnit.SECONDS);
         } catch (Exception var5) {
            this.retry(var1, var5 instanceof OfficialGateway.ApiFailure ? var5.getMessage() : "connection failed (" + var5.getClass().getSimpleName() + ")");
         }
      }
   }

   private void send(int var1, JsonElement var2) {
      JsonObject var3 = new JsonObject();
      var3.addProperty("op", var1);
      var3.add("d", var2);
      WebSocket var4 = this.socket;
      if (var4 == null) {
         throw new IllegalStateException("Gateway unavailable");
      }

      int var5 = this.generation;
      var4.sendText(var3.toString(), true).whenComplete((var2x, var3x) -> {
         if (var3x != null) {
            this.submit(() -> this.retry(var5, "send failed"));
         }
      });
   }

   private void receive(int var1, JsonObject var2) {
      if (var1 == this.generation && !this.closed) {
         try {
            int var3 = var2.get("op").getAsInt();
            JsonElement var4 = var2.get("d");
            if (var3 == 10) {
               long var10 = var4.getAsJsonObject().get("heartbeat_interval").getAsLong();
               if (var10 < 1000L || var10 > 300000L) {
                  throw new IllegalArgumentException("Invalid heartbeat");
               }

               this.awaitingAck = false;
               if (this.heartbeat != null) {
                  this.heartbeat.cancel(false);
               }

               this.heartbeat = this.loop.scheduleAtFixedRate(() -> {
                  if (var1 == this.generation && !this.closed) {
                     if (this.awaitingAck) {
                        this.retry(var1, "heartbeat timeout");
                     } else {
                        try {
                           this.heartbeatsSent.incrementAndGet();
                           this.awaitingAck = true;
                           this.send(1, this.sequence == null ? JsonNull.INSTANCE : new JsonPrimitive(this.sequence));
                        } catch (RuntimeException var3x) {
                           this.retry(var1, "heartbeat send failed");
                        }
                     }
                  }
               }, var10, var10, TimeUnit.MILLISECONDS);
               JsonObject var7 = new JsonObject();
               var7.addProperty("token", "QQBot " + this.token);
               if (this.session != null && this.sequence != null) {
                  var7.addProperty("session_id", this.session);
                  var7.addProperty("seq", this.sequence);
                  this.send(6, var7);
               } else {
                  var7.addProperty("intents", this.intents);
                  var7.add("shard", JsonParser.parseString("[0,1]"));
                  this.send(2, var7);
               }
            } else if (var3 == 11) {
               this.heartbeatsAck.incrementAndGet();
               this.lastHeartbeatAckNanos = System.nanoTime();
               this.awaitingAck = false;
            } else if (var3 == 7) {
               this.retry(var1, "server requested reconnect");
            } else if (var3 == 9) {
               this.session = null;
               this.sequence = null;
               this.token = null;
               this.retry(var1, "session rejected; check application permissions");
            } else if (var3 == 0) {
               String var5 = var2.get("t").getAsString();
               if (var5.equals("READY")) {
                  this.session = var4.getAsJsonObject().get("session_id").getAsString();
                  this.state = "ready";
                  this.outageStarted = GatewayOutage.ready(this.outageStarted, System.nanoTime(), this.failures, this.status);
                  this.failures = 0;
                  this.status.accept("Official WSS ready");
               } else {
                  if (!var5.equals("RESUMED")) {
                     Long var6 = var2.has("s") && !var2.get("s").isJsonNull() ? var2.get("s").getAsLong() : null;

                     try {
                        this.business.execute(() -> {
                           if (!this.closed && var1 == this.generation) {
                              try {
                                 this.dispatch.accept(var2);
                                 this.submit(() -> {
                                    if (var1 == this.generation && var6 != null) {
                                       this.sequence = var6;
                                    }
                                 });
                              } catch (Exception var5x) {
                                 this.submit(() -> this.retry(var1, "business event processing failed"));
                              }
                           }
                        });
                     } catch (RejectedExecutionException var8) {
                        this.retry(var1, "business queue full");
                     }

                     return;
                  }

                  this.state = "ready";
                  this.outageStarted = GatewayOutage.ready(this.outageStarted, System.nanoTime(), this.failures, this.status);
                  this.failures = 0;
               }

               if (var2.has("s") && !var2.get("s").isJsonNull()) {
                  this.sequence = var2.get("s").getAsLong();
               }
            }
         } catch (Exception var9) {
            this.retry(var1, "event processing failed");
         }
      }
   }

   private void retry(int var1, String var2) {
      if (!this.closed && var1 == this.generation) {
         this.generation++;
         this.state = "reconnecting";
         this.outageStarted = GatewayOutage.begin(this.outageStarted, System.nanoTime());
         if (this.heartbeat != null) {
            this.heartbeat.cancel(false);
         }

         WebSocket var3 = this.socket;
         this.socket = null;
         if (var3 != null) {
            var3.abort();
         }

         long var4 = Math.min(60L, 1L << Math.min(6, this.failures++));
         this.status.accept(var2 + "; retry in " + var4 + "s");

         try {
            this.loop.schedule(this::connect, var4, TimeUnit.SECONDS);
         } catch (RejectedExecutionException var7) {
         }
      }
   }

   private void serverClosed(int var1, int var2) {
      if (!this.closed && var1 == this.generation) {
         if (var2 != 4001 && var2 != 4002 && var2 != 4010 && var2 != 4011 && var2 != 4012 && var2 != 4013 && var2 != 4014 && var2 != 4914 && var2 != 4915) {
            if (var2 != 1006 && var2 != 4008 && var2 != 4009) {
               this.session = null;
               this.sequence = null;
            }

            if (var2 == 4004) {
               this.token = null;
               this.tokenUntil = 0L;
            }

            if (var2 == 1006) {
               long var7 = this.lastHeartbeatAckNanos;
               String var5 = var7 == 0L ? "none" : TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - var7) + "ms ago";
               boolean var6 = this.session != null && this.sequence != null;
               this.retry(var1, "gateway closed (1006), last heartbeat ACK=" + var5 + ", resume=" + (var6 ? "available" : "unavailable"));
            } else {
               this.retry(var1, "gateway closed (" + var2 + ")");
            }
         } else {
            this.generation++;
            this.state = "configuration-required (" + var2 + ")";
            if (this.heartbeat != null) {
               this.heartbeat.cancel(false);
            }

            WebSocket var3 = this.socket;
            this.socket = null;
            if (var3 != null) {
               var3.abort();
            }

            this.status.accept("Official WSS stopped (" + var2 + "); check application status/intents before reloading");
         }
      }
   }

   @Override
   public void close() {
      this.closed = true;
      this.state = "stopped";
      if (this.heartbeat != null) {
         this.heartbeat.cancel(false);
      }

      WebSocket var1 = this.socket;
      this.socket = null;
      if (var1 != null) {
         var1.abort();
      }

      this.business.shutdownNow();
      this.loop.shutdownNow();
      this.http.shutdownNow();
   }

   public static final class ApiFailure extends IOException {
      public ApiFailure(String var1, int var2, Integer var3) {
         super(var1 + " HTTP=" + var2 + (var3 == null ? "" : " code=" + var3));
      }
   }

   private final class Receiver implements Listener {
      final int epoch;
      final StringBuilder text = new StringBuilder();

      Receiver(int nullx) {
         this.epoch = nullx;
      }

      @Override
      public void onOpen(WebSocket var1) {
         if (!OfficialGateway.this.closed && this.epoch == OfficialGateway.this.generation) {
            OfficialGateway.this.socket = var1;
            var1.request(1L);
         } else {
            var1.abort();
         }
      }

      @Override
      public CompletionStage<?> onText(WebSocket var1, CharSequence var2, boolean var3) {
         if (!OfficialGateway.this.closed && this.epoch == OfficialGateway.this.generation) {
            if (this.text.length() + var2.length() > 262144) {
               var1.abort();
               OfficialGateway.this.submit(() -> OfficialGateway.this.retry(this.epoch, "oversized gateway message"));
               return CompletableFuture.completedFuture(null);
            }

            this.text.append(var2);
            if (var3) {
               String var4 = this.text.toString();
               this.text.setLength(0);
               if (OfficialGateway.this.loop.getQueue().size() >= 256) {
                  var1.abort();
                  OfficialGateway.this.submit(() -> OfficialGateway.this.retry(this.epoch, "gateway queue full"));
                  return CompletableFuture.completedFuture(null);
               }

               OfficialGateway.this.submit(() -> {
                  try {
                     OfficialGateway.this.receive(this.epoch, JsonParser.parseString(var4).getAsJsonObject());
                  } catch (RuntimeException var3x) {
                     OfficialGateway.this.retry(this.epoch, "invalid gateway message");
                  }
               });
            }

            var1.request(1L);
            return CompletableFuture.completedFuture(null);
         } else {
            return CompletableFuture.completedFuture(null);
         }
      }

      @Override
      public CompletionStage<?> onClose(WebSocket var1, int var2, String var3) {
         OfficialGateway.this.submit(() -> OfficialGateway.this.serverClosed(this.epoch, var2));
         return CompletableFuture.completedFuture(null);
      }

      @Override
      public void onError(WebSocket var1, Throwable var2) {
         OfficialGateway.this.submit(() -> OfficialGateway.this.retry(this.epoch, "gateway network failure"));
      }
   }

   private record SelfMember(String id, long expires) {
   }
}
