package kr.co.mycheongyak;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.account.application.KakaoIdentityProvider;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** 실제 카카오 대신 쓰는 대역입니다. 등록한 인가 코드만 성공하고, 트랜잭션 안에서 부르면 기록에 남깁니다. */
class FakeKakaoIdentityProvider implements KakaoIdentityProvider {
    final Map<String, Identity> identities = new ConcurrentHashMap<>();
    final List<String> exchangedCodes = new CopyOnWriteArrayList<>();
    final List<String> unlinked = new CopyOnWriteArrayList<>();
    final List<String> calledInsideTransaction = new CopyOnWriteArrayList<>();
    volatile boolean unlinkFails;
    /** 외부 호출 시점의 상태를 확인할 때 씁니다. */
    volatile Runnable onCall = () -> { };

    void reset() {
        identities.clear();
        exchangedCodes.clear();
        unlinked.clear();
        calledInsideTransaction.clear();
        unlinkFails = false;
        onCall = () -> { };
    }

    @Override
    public boolean configured() {
        return true;
    }

    @Override
    public URI authorizationUrl(String state) {
        return URI.create("https://kakao.example.test/authorize?state=" + state);
    }

    @Override
    public Identity exchangeCode(String code) {
        called("exchangeCode");
        exchangedCodes.add(code);
        var identity = identities.get(code);
        if (identity == null) {
            throw ApiException.dependencyUnavailable();
        }
        return identity;
    }

    @Override
    public void unlink(String providerMemberId) {
        called("unlink");
        unlinked.add(providerMemberId);
        if (unlinkFails) {
            throw ApiException.dependencyUnavailable();
        }
    }

    private void called(String operation) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            calledInsideTransaction.add(operation);
        }
        onCall.run();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Config {
        @Bean
        @Primary
        FakeKakaoIdentityProvider fakeKakaoIdentityProvider() {
            return new FakeKakaoIdentityProvider();
        }
    }
}
