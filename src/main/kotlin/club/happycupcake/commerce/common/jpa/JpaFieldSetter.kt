package club.happycupcake.commerce.common.jpa

/**
 * JPA가 필드에 직접 값을 쓰는 속성의 setter. 코드가 부르지 않아 테스트로 덮을 수 없으므로 Kover 커버리지에서 뺀다.
 * `protected set`은 엔티티 밖에서 바꾸지 못하게 할 뿐이다. JPA 플러그인이 속성을 open으로 만들어 `private set`은 쓸 수 없다.
 */
@Target(AnnotationTarget.PROPERTY_SETTER)
@Retention(AnnotationRetention.BINARY)
annotation class JpaFieldSetter
