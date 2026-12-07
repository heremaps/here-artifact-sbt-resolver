/*
 * Copyright (C) 2019-2026 HERE Europe B.V.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * SPDX-License-Identifier: Apache-2.0
 * License-Filename: LICENSE
 */

package com.here.platform.artifact.sbt.resolver.auth

import java.util.Properties

import com.here.account.auth.{JwtClientAssertionProvider, OAuth1ClientCredentialsProvider}
import com.here.account.http.HttpProvider
import com.here.account.http.apache.ApacheHttpClientProvider
import com.here.account.oauth2.{ClientAuthorizationRequestProvider, HereAccount}
import com.here.account.util.SettableSystemClock
import org.apache.http.client.config.RequestConfig
import org.apache.http.impl.client.HttpClientBuilder

private[auth] final class HereAuth(credentials: Credentials) {

  def getTokenEndpointUrl: String = credentials.tokenEndpointUrl

  lazy val getToken: String = {
    val provider = HereAuth.createClientAuthorizationRequestProvider(credentials)
    val httpProvider = HereAuth.createHttpProvider()
    try {
      val tokenEndpoint = HereAccount.getTokenEndpoint(httpProvider, provider)
      tokenEndpoint.requestToken(provider.getNewAccessTokenRequest()).getAccessToken
    } finally {
      httpProvider.close()
    }
  }

  def getUser: Option[String] = credentials.userId
}

object HereAuth {

  private val OAUTH_CONNECTION_TIMEOUT_IN_MS = 20000
  private val OAUTH_REQUEST_TIMEOUT_IN_MS = 20000

  private lazy val instance = new HereAuth(Credentials.loadHereCredentials())

  def getTokenEndpointUrl: String = instance.getTokenEndpointUrl

  def getToken: String = instance.getToken

  def getUser: Option[String] = instance.getUser

  private[auth] def createClientAuthorizationRequestProvider(
      credentials: Credentials
  ): ClientAuthorizationRequestProvider = credentials match {
    case accessKey: HereAccountCredentials =>
      new OAuth1ClientCredentialsProvider(
        new SettableSystemClock(), accessKey.tokenEndpointUrl, accessKey.accessKeyId,
        accessKey.accessKeySecret, accessKey.scope.orNull)
    case jwt: HerePrivateKeyJwtCredentials =>
      val properties = new Properties()
      properties.setProperty(JwtClientAssertionProvider.TOKEN_ENDPOINT_URL_PROPERTY, jwt.tokenEndpointUrl)
      properties.setProperty(JwtClientAssertionProvider.CLIENT_ID_PROPERTY, jwt.clientId)
      properties.setProperty(JwtClientAssertionProvider.PRIVATE_KEY_PROPERTY, jwt.privateKey)
      jwt.scope.foreach(properties.setProperty(JwtClientAssertionProvider.TOKEN_SCOPE_PROPERTY, _))
      jwt.keyId.foreach(properties.setProperty(JwtClientAssertionProvider.KEY_ID_PROPERTY, _))
      jwt.signingAlgorithm.foreach(properties.setProperty(JwtClientAssertionProvider.SIGNING_ALGORITHM_PROPERTY, _))
      new JwtClientAssertionProvider(new SettableSystemClock(), properties)
  }

  /**
    * Creates the HttpProvider to use for HereAccount.
    * This must add in any proxy settings that sbt is aware of
    * and forward them into the underlying http client
    */
  def createHttpProvider(): HttpProvider = {
    val requestConfigBuilder = RequestConfig.custom
      .setConnectTimeout(OAUTH_CONNECTION_TIMEOUT_IN_MS)
      .setConnectionRequestTimeout(OAUTH_REQUEST_TIMEOUT_IN_MS)
    val clientBuilder =
      HttpClientBuilder.create.useSystemProperties
        .setDefaultRequestConfig(requestConfigBuilder.build)
    ApacheHttpClientProvider.builder
      .setHttpClient(clientBuilder.build)
      .setDoCloseHttpClient(true)
      .build
  }
}
