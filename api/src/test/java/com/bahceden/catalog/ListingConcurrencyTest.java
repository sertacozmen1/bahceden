package com.bahceden.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bahceden.common.security.AccessTokenIssuer;
import com.bahceden.common.web.ApiErrorCode;
import com.bahceden.support.ListingFixtures;
import com.bahceden.support.MutableClock;
import com.bahceden.support.OrderFlows;
import com.bahceden.support.RecordingMailSender;
import com.bahceden.support.ScriptedPaymentProvider;
import com.bahceden.support.TestImages;
import com.bahceden.support.TestcontainersConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Aynı ilanı aynı anda değiştiren işlemler birbirini ezmez (product-listings
 * spec'i "Eşzamanlı ilan değişiklikleri birbirini ezmez" ve stok senaryoları;
 * fix-listing-lost-updates D1, D2).
 *
 * <p>Yarışlar süreyle değil kapıyla kurulur: fotoğraf işleme, test bırakana
 * kadar bekletilir; bu arada satış ya da kaldırma tamamlanır.
 */
@Tag("critical")
@Tag("integration")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({TestcontainersConfig.class, RecordingMailSender.Config.class, MutableClock.Config.class,
        ScriptedPaymentProvider.Config.class})
@DisplayName("Eşzamanlı ilan değişiklikleri")
class ListingConcurrencyTest {

    private static final String SELLER_URL = "/api/v1/sellers/me/products/";
    private static final long PRICE = 5000;
    private static final int STOCK = 10;
    private static final int SOLD = 3;
    private static final long TIMEOUT_SECONDS = 30;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MutableClock clock;

    @Autowired
    private AccessTokenIssuer accessTokens;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ScriptedPaymentProvider paymentProvider;

    @MockitoSpyBean
    private PhotoProcessor photoProcessor;

    @MockitoSpyBean
    private RecordingMailSender mail;

    private final ExecutorService executor = Executors.newFixedThreadPool(3);

    private ListingFixtures fixtures;
    private OrderFlows orders;
    private long buyer;
    private String buyerToken;
    private String sellerToken;
    private String adminToken;
    private long productId;

    @BeforeEach
    void setUp() {
        clock.advance(Duration.ofDays(1));
        paymentProvider.reset();
        fixtures = new ListingFixtures(jdbc, accessTokens);
        fixtures.cleanUp();
        orders = new OrderFlows(mockMvc, jdbc, objectMapper, fixtures);
        buyer = fixtures.account("alici@ornek.test", "tr", "ROLE_CUSTOMER");
        buyerToken = fixtures.token(buyer, "ROLE_CUSTOMER");
        adminToken = fixtures.token(fixtures.account("admin@ornek.test", "tr", "ROLE_ADMIN"), "ROLE_ADMIN");
        var seller = fixtures.approvedSeller("uretici@ornek.test");
        fixtures.activePayoutAccount(seller);
        sellerToken = fixtures.sellerToken(seller);
        productId = fixtures.publishedProduct(seller, "domates", PRICE, STOCK);
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
        fixtures.cleanUp();
    }

    @Test
    @DisplayName("Fotoğraf işlenirken satış: ödeme beklemez, fotoğraf eklenir, stok geri dönmez")
    void fotograf_islenirken_satis() throws Exception {
        var gate = holdPhotoProcessing(1);
        var upload = upload();
        gate.awaitArrival();

        // Ödeme ayrı iş parçacığında: kilidi bekleseydi test burada süre aşımına düşerdi.
        within(executor.submit(this::sell));
        assertThat(upload).isNotDone();
        gate.open();

        assertThat(within(upload).getStatus()).isEqualTo(200);
        assertThat(stock()).isEqualTo(STOCK - SOLD);
        assertThat(photoCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("Fotoğraf işlenirken admin kaldırır: fotoğraf eklenir, ilan REMOVED kalır")
    void fotograf_islenirken_kaldirma() throws Exception {
        var gate = holdPhotoProcessing(1);
        var upload = upload();
        gate.awaitArrival();

        remove().andExpect(status().isOk());
        gate.open();

        assertThat(within(upload).getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("select status from products where id = ?", String.class, productId))
                .isEqualTo("REMOVED");
        assertThat(photoCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("4 fotoğraflı ilana aynı anda iki yükleme: biri eklenir, diğeri sınıra takılır")
    void eszamanli_iki_yukleme() throws Exception {
        for (int position = 0; position < ListingService.MAX_PHOTOS - 1; position++) {
            assertThat(within(upload()).getStatus()).isEqualTo(200);
        }
        var gate = holdPhotoProcessing(2);
        var first = upload();
        var second = upload();
        gate.awaitArrival();
        gate.open();

        var responses = List.of(within(first), within(second));

        assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactlyInAnyOrder(200, 409);
        var rejected = responses.stream().filter(response -> response.getStatus() == 409).findFirst().orElseThrow();
        assertThat(rejected.getContentAsString()).contains(ApiErrorCode.PRODUCT_PHOTO_LIMIT_REACHED.name());
        assertThat(photoCount()).isEqualTo(ListingService.MAX_PHOTOS);
    }

    @Test
    @DisplayName("Kaldırma e-postası karar kalıcı olduktan sonra gider: SMTP beklerken satır kilitli kalmaz")
    void kaldirma_epostasi_committen_sonra() throws Exception {
        var statusAtSend = new CompletableFuture<String>();
        doAnswer(invocation -> {
            // Başka bağlantıdan okunur: yalnızca commit edilmiş durum görünür.
            statusAtSend.complete(within(executor.submit(() ->
                    jdbc.queryForObject("select status from products where id = ?", String.class, productId))));
            return invocation.callRealMethod();
        }).when(mail).send(anyString(), anyString(), anyString());

        remove().andExpect(status().isOk());

        assertThat(statusAtSend).isCompletedWithValue("REMOVED");
    }

    @Test
    @DisplayName("Sayfa açıkken satış, satıcı yalnızca açıklamayı değiştirir: açıklama kaydedilir, stok geri dönmez")
    void dokunulmayan_stok_ezilmez() throws Exception {
        sell();

        save(STOCK, STOCK, "Sabah toplandı.")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stockQuantity").value(STOCK - SOLD))
                .andExpect(jsonPath("$.description").value("Sabah toplandı."));

        assertThat(stock()).isEqualTo(STOCK - SOLD);
    }

    @Test
    @DisplayName("Sayfa açıkken satış, satıcı stoğu değiştirir: 409, alan hatası, hiçbir alan değişmez; güncel değerle kaydedilir")
    void eski_degere_dayanan_stok_reddedilir() throws Exception {
        sell();
        var before = jdbc.queryForMap("select * from products where id = ?", productId);

        save(15, STOCK, "Yeni açıklama")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRODUCT_STOCK_CHANGED"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("stockQuantity"));
        assertThat(jdbc.queryForMap("select * from products where id = ?", productId)).isEqualTo(before);

        save(15, STOCK - SOLD, "Yeni açıklama").andExpect(status().isOk());
        assertThat(stock()).isEqualTo(15);
    }

    @Test
    @DisplayName("Satış yokken stok değişikliği yazılır; beklenen stok gönderilmezse stok olduğu gibi yazılır")
    void stok_degisikligi_yazilir() throws Exception {
        save(25, STOCK, null).andExpect(status().isOk());
        assertThat(stock()).isEqualTo(25);

        save(4, null, null).andExpect(status().isOk());
        assertThat(stock()).isEqualTo(4);
    }

    @Test
    @DisplayName("Negatif beklenen stok alan hatasıdır")
    void negatif_beklenen_stok() throws Exception {
        save(5, -1, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("expectedStockQuantity"));
        assertThat(stock()).isEqualTo(STOCK);
    }

    private ResultActions save(int stockQuantity, Integer expectedStockQuantity, String description) throws Exception {
        var body = new HashMap<String, Object>(Map.of("name", "Domates", "unit", "KILOGRAM", "priceAmount", PRICE,
                "stockQuantity", stockQuantity));
        body.put("expectedStockQuantity", expectedStockQuantity);
        body.put("description", description);
        return mockMvc.perform(put(SELLER_URL + productId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + sellerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    private String sell() throws Exception {
        fixtures.cartItem(buyer, productId, SOLD);
        return orders.paidOrder(buyer, buyerToken);
    }

    private ResultActions remove() throws Exception {
        return mockMvc.perform(post("/api/v1/admin/products/" + productId + "/remove")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("reason", "Fotoğraflar ürünü göstermiyor."))));
    }

    private Future<MockHttpServletResponse> upload() {
        Callable<MockHttpServletResponse> request = () -> mockMvc.perform(multipart(SELLER_URL + productId + "/photos")
                        .file(new MockMultipartFile("photo", "domates.jpg", "image/jpeg", TestImages.jpeg(60, 30)))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + sellerToken))
                .andReturn().getResponse();
        return executor.submit(request);
    }

    private int stock() {
        return jdbc.queryForObject("select stock_quantity from products where id = ?", Integer.class, productId);
    }

    private int photoCount() {
        return jdbc.queryForObject("select count(*) from product_photos where product_id = ?", Integer.class, productId);
    }

    private static <T> T within(Future<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    /** Sonraki fotoğraf işlemlerini kapıda bekletir. */
    private Gate holdPhotoProcessing(int uploads) {
        var gate = new Gate(new CountDownLatch(uploads), new CountDownLatch(1));
        doAnswer(invocation -> {
            gate.arrived.countDown();
            if (!gate.opened.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("Fotoğraf kapısı açılmadı");
            }
            return invocation.callRealMethod();
        }).when(photoProcessor).process(any(byte[].class));
        return gate;
    }

    private record Gate(CountDownLatch arrived, CountDownLatch opened) {

        void awaitArrival() throws InterruptedException {
            assertThat(arrived.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
        }

        void open() {
            opened.countDown();
        }
    }
}
