package kr.co.mycheongyak;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 마이청약 백엔드 애플리케이션의 시작점(main)입니다.
 *
 * <h2>무엇을 하나요?</h2>
 * {@code main} 메서드가 실행되면 Spring Boot가 다음 순서로 서버를 준비합니다.
 * <ol>
 *   <li>{@code application.yml}과 활성 프로필(local, test, demo 등)을 읽어 설정을 결정합니다.</li>
 *   <li>이 클래스가 있는 {@code kr.co.mycheongyak} 패키지와 그 하위 패키지를 훑어(컴포넌트 스캔)
 *       {@code @RestController}, {@code @Service}, {@code @Component}, {@code @Configuration}이 붙은
 *       클래스를 찾아 객체(Bean)로 만듭니다.</li>
 *   <li>각 객체가 생성자에서 요구하는 다른 객체를 찾아 넣어 줍니다(의존성 주입, DI).</li>
 *   <li>DB 연결(HikariCP), JPA, Spring Security 필터, 내장 Tomcat 웹 서버를 켭니다.</li>
 * </ol>
 *
 * <h2>왜 이 위치에 있어야 하나요?</h2>
 * {@code @SpringBootApplication}은 "이 패키지 아래를 스캔하라"는 뜻도 포함합니다.
 * 새 클래스를 {@code kr.co.mycheongyak} 바깥 패키지에 만들면 Spring이 찾지 못해
 * Controller가 등록되지 않고 404가 납니다. 새 기능은 반드시 이 패키지 하위에 만드세요.
 *
 * <p>전체 기동 과정과 요청 흐름은 {@code docs/LEARNING_GUIDE.md}의 "애플리케이션이 시작되는 과정"을 참고하세요.
 */
@SpringBootApplication
@EnableScheduling
public class MyCheongyakApplication {
    public static void main(String[] args) {
        SpringApplication.run(MyCheongyakApplication.class, args);
    }
}
