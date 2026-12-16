package org.mifos.identityaccountmapper.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mifos.identityaccountmapper.data.BeneficiaryDTO;
import org.mifos.identityaccountmapper.data.CallbackRequestDTO;
import org.mifos.identityaccountmapper.data.RequestDTO;
import org.mifos.identityaccountmapper.domain.ErrorTracking;
import org.mifos.identityaccountmapper.domain.IdentityDetails;
import org.mifos.identityaccountmapper.domain.PaymentModalityDetails;
import org.mifos.identityaccountmapper.service.AddUpdatePaymentModalityService;
import org.mifos.identityaccountmapper.service.BeneficiaryValidator;
import org.mifos.identityaccountmapper.service.FetchBeneficiariesService;
import org.mifos.identityaccountmapper.service.PayeeModalityCache;
import org.mifos.identityaccountmapper.service.RegisterBeneficiaryService;
import org.mifos.identityaccountmapper.service.SendCallbackService;
import org.mockito.AdditionalAnswers;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * PHEE-506: the V4 UNIQUE indexes, and what the services do with them, against MySQL. Each test commits (no test
 * transaction), so two threads see each other's rows.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Testcontainers(disabledWithoutDocker = true)
class RegistrationIntegrityTest {

    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 1, 1, 0, 0);

    private static final String INSTITUTION = "tenant-a";
    private static final String CALLBACK = "http://callback.example/register";

    @SpringBootConfiguration
    @EntityScan(basePackageClasses = PaymentModalityDetails.class)
    @EnableJpaRepositories(basePackageClasses = PaymentModalityRepository.class)
    static class JpaOnly {}

    @DynamicPropertySource
    static void mysql(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> MySqlTestDatabase.urlFor("integrity"));
        registry.add("spring.datasource.username", () -> "root");
        registry.add("spring.datasource.password", () -> MySqlTestDatabase.ROOT_PASSWORD);
    }

    @Autowired
    private MasterRepository masterRepository;
    @Autowired
    private PaymentModalityRepository paymentModalityRepository;
    @Autowired
    private ErrorTrackingRepository errorTrackingRepository;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final SendCallbackService sendCallbackService = mock(SendCallbackService.class);

    @BeforeEach
    void emptyTables() {
        paymentModalityRepository.deleteAll();
        masterRepository.deleteAll();
        errorTrackingRepository.deleteAll();
        when(sendCallbackService.sendCallback(anyString(), anyString())).thenReturn(true);
        when(sendCallbackService.createRequestBody(org.mockito.ArgumentMatchers.anyList(), anyString())).thenCallRealMethod();
        org.mockito.Mockito.doCallRealMethod().when(sendCallbackService).deliverIfRequested(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void theDatabaseRejectsASecondIdentityForTheSamePayee() {
        masterRepository.saveAndFlush(new IdentityDetails("m1", INSTITUTION, CREATED, "payee"));

        assertThatThrownBy(() -> masterRepository.saveAndFlush(new IdentityDetails("m2", INSTITUTION, CREATED, "payee")))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> masterRepository.saveAndFlush(new IdentityDetails("m1", "tenant-b", CREATED, "other")))
                .isInstanceOf(DataIntegrityViolationException.class);
        // the same payee with another institution is a different identity
        masterRepository.saveAndFlush(new IdentityDetails("m3", "tenant-b", CREATED, "payee"));
    }

    @Test
    void twoRegistrationsAtOnceGiveOneRowAndOneAlreadyRegistered() throws Exception {
        // both threads wait here, after the "is it registered?" check and before the insert, so both pass the check
        CyclicBarrier bothChecked = new CyclicBarrier(2);
        BeneficiaryValidator validator = new BeneficiaryValidator() {

            @Override
            public Boolean validateFinancialAddress(String financialAddress) {
                try {
                    bothChecked.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException | BrokenBarrierException | TimeoutException e) {
                    throw new IllegalStateException(e);
                }
                return super.validateFinancialAddress(financialAddress);
            }
        };
        RegisterBeneficiaryService service = new RegisterBeneficiaryService(masterRepository, errorTrackingRepository,
                paymentModalityRepository, sendCallbackService, objectMapper, new TransactionTemplate(transactionManager));
        ReflectionTestUtils.setField(service, "beneficiaryValidator", validator);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<?>> runs = new ArrayList<>();
            for (String requestId : new String[] { "111111111111", "222222222222" }) {
                runs.add(pool.submit(() -> service.registerBeneficiary(CALLBACK, request(requestId, "payee-1", "00"), INSTITUTION)));
            }
            for (Future<?> run : runs) {
                assertThat(((org.mifos.identityaccountmapper.data.BeneficiaryOutcome) run.get(30, TimeUnit.SECONDS)).error()).isNull();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(masterRepository.findAll()).singleElement().satisfies(identity -> {
            assertThat(identity.getPayeeIdentity()).isEqualTo("payee-1");
            assertThat(paymentModalityRepository.findByMasterId(identity.getMasterId())).hasSize(1);
        });
        // the loser's modality row was rolled back with its identity
        assertThat(paymentModalityRepository.findAll()).hasSize(1);

        ArgumentCaptor<String> callbacks = ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(sendCallbackService, org.mockito.Mockito.times(2)).sendCallback(callbacks.capture(),
                org.mockito.ArgumentMatchers.eq(CALLBACK));
        List<Integer> failed = new ArrayList<>();
        for (String body : callbacks.getAllValues()) {
            CallbackRequestDTO callback = objectMapper.readValue(body, CallbackRequestDTO.class);
            failed.add(callback.getNumberFailedCases());
            if (callback.getNumberFailedCases() == 1) {
                assertThat(callback.getFailedCases()).singleElement()
                        .satisfies(failure -> assertThat(failure.getFailureReason()).isEqualTo("Beneficiary already registered"));
            }
        }
        assertThat(failed).containsExactlyInAnyOrder(0, 1);
    }

    @Test
    void anUpdateWithoutAModalityKeepsTheStoredOne() {
        masterRepository.saveAndFlush(new IdentityDetails("m1", INSTITUTION, CREATED, "payee"));
        paymentModalityRepository.saveAndFlush(new PaymentModalityDetails("m1", "old-account", "00", "bank-a"));
        AddUpdatePaymentModalityService service = new AddUpdatePaymentModalityService(masterRepository, errorTrackingRepository,
                paymentModalityRepository, sendCallbackService, objectMapper, new TransactionTemplate(transactionManager));
        ReflectionTestUtils.setField(service, "payeeModalityCache", mock(PayeeModalityCache.class));

        service.updateModalityDetails(new BeneficiaryDTO("payee", null, "new-account", null), true, new ArrayList<>(), "333333333333",
                "payee", INSTITUTION);

        assertThat(paymentModalityRepository.findByMasterId("m1")).singleElement().satisfies(stored -> {
            assertThat(stored.getModality()).isEqualTo("00");
            assertThat(stored.getDestinationAccount()).isEqualTo("new-account");
            assertThat(stored.getInstitutionCode()).isEqualTo("bank-a");
        });
    }

    /**
     * #24: an update whose save fails leaves the stored modality as it was; the failure is recorded in error_tracking
     * and listed for the callback with a generic reason, not the database's message (which holds SQL and the payee's
     * values).
     */
    @Test
    void aFailedUpdateKeepsTheStoredModalityAndRecordsAGenericReason() {
        masterRepository.saveAndFlush(new IdentityDetails("m2", INSTITUTION, CREATED, "payee-2"));
        paymentModalityRepository.saveAndFlush(new PaymentModalityDetails("m2", "old-account", "00", "bank-a"));
        AddUpdatePaymentModalityService service = new AddUpdatePaymentModalityService(masterRepository, errorTrackingRepository,
                paymentModalityRepository, sendCallbackService, objectMapper, new TransactionTemplate(transactionManager));
        ReflectionTestUtils.setField(service, "payeeModalityCache", mock(PayeeModalityCache.class));
        List<ErrorTracking> failures = new ArrayList<>();

        // longer than the destination_account column: the save fails in the database
        service.updateModalityDetails(new BeneficiaryDTO("payee-2", "01", "x".repeat(300), null), true, failures, "444444444444", "payee-2",
                INSTITUTION);

        assertThat(paymentModalityRepository.findByMasterId("m2")).singleElement().satisfies(stored -> {
            assertThat(stored.getModality()).isEqualTo("00");
            assertThat(stored.getDestinationAccount()).isEqualTo("old-account");
        });
        assertThat(failures).singleElement()
                .satisfies(failure -> assertThat(failure.getErrorDescription()).isEqualTo("Could not update the payment modality"));
        assertThat(errorTrackingRepository.findAll()).anySatisfy(row -> assertThat(row.getRequestId()).isEqualTo("444444444444"));
    }

    @Test
    void anUnknownPayeeIsNotFound() {
        masterRepository.saveAndFlush(new IdentityDetails("m1", INSTITUTION, CREATED, "payee"));
        FetchBeneficiariesService service = new FetchBeneficiariesService(masterRepository, paymentModalityRepository);

        assertThat(service.fetchBeneficiary("nobody", INSTITUTION)).isEmpty();
        assertThat(service.fetchBeneficiary("payee", "tenant-b")).isEmpty();
        assertThat(service.fetchBeneficiary("payee", INSTITUTION)).isPresent();
    }

    /**
     * PHEE-505: two adds for the same payee at the same moment, with different accounts. Both read the row with no
     * modality set; only one may set it. The other was told it succeeded too, and the later save silently won.
     */
    @Test
    void twoAddsAtOnceGiveOneModalityAndOneAlreadyRegistered() throws Exception {
        masterRepository.saveAndFlush(new IdentityDetails("m1", INSTITUTION, CREATED, "payee"));
        paymentModalityRepository.saveAndFlush(new PaymentModalityDetails("m1", null, null, null));
        // both threads wait here, after reading the row (no modality yet) and before writing it
        CyclicBarrier bothRead = new CyclicBarrier(2);
        PaymentModalityRepository real = paymentModalityRepository;
        PaymentModalityRepository waitingAfterRead = mock(PaymentModalityRepository.class, AdditionalAnswers.delegatesTo(real));
        when(waitingAfterRead.findByMasterId(anyString())).thenAnswer(read -> {
            List<PaymentModalityDetails> rows = real.findByMasterId(read.getArgument(0));
            bothRead.await(10, TimeUnit.SECONDS);
            return rows;
        });
        AddUpdatePaymentModalityService service = new AddUpdatePaymentModalityService(masterRepository, errorTrackingRepository,
                waitingAfterRead, sendCallbackService, objectMapper, new TransactionTemplate(transactionManager));
        ReflectionTestUtils.setField(service, "payeeModalityCache", mock(PayeeModalityCache.class));

        List<List<ErrorTracking>> errors = List.of(new ArrayList<>(), new ArrayList<>());
        String[] accounts = { "account-a", "account-b" };
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<?>> runs = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                int run = i;
                runs.add(pool.submit(() -> service.addModalityDetails(new BeneficiaryDTO("payee", "00", accounts[run], "bank-a"), true,
                        errors.get(run), "44444444444" + run, "payee", INSTITUTION)));
            }
            for (Future<?> run : runs) {
                assertThat(run.get(30, TimeUnit.SECONDS)).isNull();
            }
        } finally {
            pool.shutdownNow();
        }

        int winner = errors.get(0).isEmpty() ? 0 : 1;
        assertThat(errors.get(winner)).isEmpty();
        assertThat(errors.get(1 - winner)).singleElement().satisfies(
                failure -> assertThat(failure.getErrorDescription()).isEqualTo("Beneficiary already registered with other Modality"));
        assertThat(paymentModalityRepository.findByMasterId("m1")).singleElement().satisfies(stored -> {
            assertThat(stored.getModality()).isEqualTo("00");
            assertThat(stored.getDestinationAccount()).isEqualTo(accounts[winner]);
        });
    }

    /** An add sets the modality, and keeps the stored account and institution code where the request gives none. */
    @Test
    void anAddWithoutAnAccountKeepsTheStoredOne() {
        masterRepository.saveAndFlush(new IdentityDetails("m1", INSTITUTION, CREATED, "payee"));
        paymentModalityRepository.saveAndFlush(new PaymentModalityDetails("m1", "stored-account", null, "bank-a"));
        AddUpdatePaymentModalityService service = new AddUpdatePaymentModalityService(masterRepository, errorTrackingRepository,
                paymentModalityRepository, sendCallbackService, objectMapper, new TransactionTemplate(transactionManager));
        ReflectionTestUtils.setField(service, "payeeModalityCache", mock(PayeeModalityCache.class));
        List<ErrorTracking> errors = new ArrayList<>();

        service.addModalityDetails(new BeneficiaryDTO("payee", "01", null, null), true, errors, "555555555555", "payee", INSTITUTION);

        assertThat(errors).isEmpty();
        assertThat(paymentModalityRepository.findByMasterId("m1")).singleElement().satisfies(stored -> {
            assertThat(stored.getModality()).isEqualTo("01");
            assertThat(stored.getDestinationAccount()).isEqualTo("stored-account");
            assertThat(stored.getInstitutionCode()).isEqualTo("bank-a");
        });
    }

    private static RequestDTO request(String requestId, String payee, String modality) {
        return new RequestDTO(requestId, INSTITUTION, List.of(new BeneficiaryDTO(payee, modality, "123456789012", "bank-a")));
    }
}
