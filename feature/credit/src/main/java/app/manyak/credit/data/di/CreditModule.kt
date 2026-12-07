package app.manyak.credit.data.di

import app.manyak.common.domain.credit.AttendanceClaimer
import app.manyak.common.domain.credit.CreditPolicyRepository
import app.manyak.common.domain.credit.CreditTransactionReader
import app.manyak.common.domain.credit.TrialsRepository
import app.manyak.credit.data.billing.GooglePlayBilling
import app.manyak.credit.data.purchase.GooglePlayPurchaseCrediting
import app.manyak.credit.data.repository.CreditPolicyRepositoryImpl
import app.manyak.credit.data.repository.CreditPurchaseRepositoryImpl
import app.manyak.credit.data.repository.CreditRepositoryImpl
import app.manyak.credit.data.repository.TrialsRepositoryImpl
import app.manyak.credit.domain.CreditPurchaseRepository
import app.manyak.credit.domain.CreditRepository
import app.manyak.credit.domain.PurchaseCrediting
import app.manyak.credit.domain.StoreBilling
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class CreditModule {
    @Binds
    @Singleton
    abstract fun bindCreditRepository(impl: CreditRepositoryImpl): CreditRepository

    @Binds
    @Singleton
    abstract fun bindAttendanceClaimer(impl: CreditRepositoryImpl): AttendanceClaimer

    @Binds
    @Singleton
    abstract fun bindCreditTransactionReader(impl: CreditRepositoryImpl): CreditTransactionReader

    @Binds
    @Singleton
    abstract fun bindCreditPolicyRepository(impl: CreditPolicyRepositoryImpl): CreditPolicyRepository

    @Binds
    @Singleton
    abstract fun bindTrialsRepository(impl: TrialsRepositoryImpl): TrialsRepository

    @Binds
    @Singleton
    abstract fun bindCreditPurchaseRepository(impl: CreditPurchaseRepositoryImpl): CreditPurchaseRepository

    @Binds
    @Singleton
    abstract fun bindStoreBilling(impl: GooglePlayBilling): StoreBilling

    @Binds
    @Singleton
    abstract fun bindPurchaseCrediting(impl: GooglePlayPurchaseCrediting): PurchaseCrediting
}
