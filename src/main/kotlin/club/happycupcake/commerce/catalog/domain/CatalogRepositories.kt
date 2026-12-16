package club.happycupcake.commerce.catalog.domain

import java.util.UUID
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.domain.Specification
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.JpaSpecificationExecutor
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

interface CategoryRepository : JpaRepository<Category, UUID> {

    fun findAllByOrderByDisplayOrderAscIdAsc(): List<Category>
}

interface ProductRepository : JpaRepository<Product, UUID>, JpaSpecificationExecutor<Product> {

    /** 목록은 카테고리를 함께 읽는다. 사진은 `default_batch_fetch_size`로 한 번에 읽는다. */
    @EntityGraph(attributePaths = ["category"])
    override fun findAll(spec: Specification<Product>, pageable: Pageable): Page<Product>

    @EntityGraph(attributePaths = ["category", "images"])
    fun findWithImagesById(id: UUID): Product?

    /**
     * 재고를 예약한다(BACKEND_GUIDE "재고 예약"). 읽고 나서 쓰지 않고 조건부 UPDATE 한 문장으로 확인과 차감을 같이 한다.
     * 바뀐 행이 0이면 재고가 부족하다. 여러 상품은 id 오름차순으로 부른다.
     */
    @Modifying
    @Query("update Product p set p.stockQuantity = p.stockQuantity - :quantity where p.id = :id and p.stockQuantity >= :quantity")
    fun reserveStock(id: UUID, quantity: Int): Int

    /** 취소와 만료가 예약한 재고를 돌려준다. */
    @Modifying
    @Query("update Product p set p.stockQuantity = p.stockQuantity + :quantity where p.id = :id")
    fun releaseStock(id: UUID, quantity: Int): Int
}
