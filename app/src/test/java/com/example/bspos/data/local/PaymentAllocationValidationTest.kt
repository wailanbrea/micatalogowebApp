package com.example.bspos.data.local

import com.example.bspos.data.local.dao.PaymentDao
import com.example.bspos.data.local.entity.*
import com.example.bspos.domain.model.PaymentMethod
import com.example.bspos.domain.model.SalePaymentType
import com.example.bspos.domain.model.SaleStatus
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/** Executes the real DAO validation with in-memory query results; no device or server. */
class PaymentAllocationValidationTest {
    private val shop = "collection-regression"
    private val customer = UUID.randomUUID()
    private val at = Instant.EPOCH
    private fun sale() = SaleEntity(UUID.randomUUID(), "QA-PARTIAL", customer, date = at,
        subtotal = 325_000, total = 325_000, paidAmount = 135_000, pendingAmount = 190_000,
        paymentType = SalePaymentType.MIXED, createdAt = at, updatedAt = at,
        tenant = TenantMetadata.assigned(shop))

    private class FakeDao(var sale: SaleEntity, val alreadyAllocated: Long) : PaymentDao() {
        val receipts = mutableListOf<PaymentEntity>()
        val rows = mutableListOf<PaymentAllocationEntity>()
        override suspend fun findSale(id: UUID, shopId: String?) = sale.takeIf { it.id == id && it.tenant.shopId == shopId }
        override suspend fun allocatedAmount(saleId: UUID, shopId: String?) = alreadyAllocated
        override suspend fun insertPayment(payment: PaymentEntity) { receipts += payment }
        override suspend fun insertAllocations(rows: List<PaymentAllocationEntity>) { this.rows += rows }
        override fun observeAll(shopId: String?) = flowOf(receipts.toList())
        override fun observeHistory(shopId: String?) = flowOf(receipts.toList())
        override fun observeForCustomer(customerId: UUID, shopId: String?) = flowOf(receipts.filter { it.customerId == customerId })
        override fun observeAllocations(paymentId: UUID, shopId: String?) = flowOf(rows.filter { it.paymentId == paymentId })
        override suspend fun findPayment(id: UUID, shopId: String) = receipts.find { it.id == id }
        override suspend fun allocations(id: UUID, shopId: String) = rows.filter { it.paymentId == id }
    }

    private suspend fun collect(dao: FakeDao, amount: Long, customerId: UUID = customer) {
        val id = UUID.randomUUID()
        dao.insertWithAllocations(PaymentEntity(id, "QA-$id", customerId, date = at, amount = amount,
            method = PaymentMethod.TRANSFER, createdAt = at, tenant = TenantMetadata.assigned(shop)),
            listOf(PaymentAllocationEntity(UUID.randomUUID(), id, dao.sale.id, amount)))
    }

    @Test fun remaining1900CanBeCollectedAfterAnEarlier1350Payment() = runTest {
        val dao = FakeDao(sale(), 135_000)
        collect(dao, 190_000)
        assertEquals(190_000L, dao.receipts.single().amount)
        assertEquals(TenantMetadata.assigned(shop), dao.rows.single().tenant)
    }

    @Test fun anotherPartialPaymentDoesNotSubtractEarlierAllocationsTwice() = runTest {
        val dao = FakeDao(sale(), 135_000)
        collect(dao, 100_000)
        assertEquals(100_000L, dao.rows.single().allocatedAmount)
    }

    @Test fun outstandingBalanceStillCapsThePaymentWhenAllocationsAreMissingLocally() = runTest {
        val dao = FakeDao(sale(), 0)
        try { collect(dao, 190_001); fail("Overpayment accepted") }
        catch (error: IllegalArgumentException) { assertTrue(error.message.orEmpty().contains("saldo pendiente")) }
        assertTrue(dao.receipts.isEmpty())
    }

    @Test fun historicalAllocationsStillCapThePaymentIfThePendingProjectionIsStale() = runTest {
        val dao = FakeDao(sale().copy(pendingAmount = 325_000), 135_000)
        try { collect(dao, 190_001); fail("Allocation overpayment accepted") }
        catch (error: IllegalArgumentException) { assertTrue(error.message.orEmpty().contains("saldo pendiente")) }
        assertTrue(dao.receipts.isEmpty())
    }

    @Test fun overpaymentWrongCustomerAndVoidedInvoiceRemainRejected() = runTest {
        val dao = FakeDao(sale(), 135_000)
        for (attempt in listOf<suspend () -> Unit>(
            { collect(dao, 190_001) },
            { collect(dao, 100, UUID.randomUUID()) },
            { dao.sale = dao.sale.copy(status = SaleStatus.CANCELLED); collect(dao, 100) }
        )) {
            try { attempt(); fail("Unsafe collection accepted") } catch (_: IllegalArgumentException) { }
        }
        assertTrue(dao.receipts.isEmpty())
        assertTrue(dao.rows.isEmpty())
    }
}
