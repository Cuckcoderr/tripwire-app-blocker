package com.tripwire.app.di

import com.tripwire.app.core.policy.DefaultPolicyEngine
import com.tripwire.app.core.policy.PolicyEngine
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class PolicyModule {
    @Binds
    abstract fun bindPolicyEngine(impl: DefaultPolicyEngine): PolicyEngine
}
