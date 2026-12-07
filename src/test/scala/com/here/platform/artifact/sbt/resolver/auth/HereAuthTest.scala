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

import java.net.{InetSocketAddress, URLDecoder}
import java.nio.charset.StandardCharsets.{US_ASCII, UTF_8}
import java.nio.file.Files
import java.security.{KeyPairGenerator, Signature}
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

import com.here.account.auth.{JwtClientAssertionProvider, OAuth1ClientCredentialsProvider}
import com.here.platform.artifact.sbt.resolver.UnitSpec
import com.sun.net.httpserver.HttpServer

class HereAuthTest extends UnitSpec {

  private lazy val keyPair = {
    val generator = KeyPairGenerator.getInstance("RSA")
    generator.initialize(2048)
    generator.generateKeyPair()
  }

  private def inlineKey: String = Base64.getEncoder.encodeToString(keyPair.getPrivate.getEncoded)

  private def jwtCredentials(endpoint: String, key: String): HerePrivateKeyJwtCredentials =
    HerePrivateKeyJwtCredentials(Some("test-user"), "test-client", key, endpoint,
      Some("test-scope"), Some("test-key-id"), None)

  private case class TokenRequest(method: String, authorization: Option[String], form: Map[String, String])

  private def withTokenServer(test: (String, CopyOnWriteArrayList[TokenRequest]) => Unit): Unit = {
    val requests = new CopyOnWriteArrayList[TokenRequest]()
    val server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/oauth2/token", exchange => {
      val body = new String(exchange.getRequestBody.readAllBytes(), UTF_8)
      val form = body.split("&").map { pair =>
        val parts = pair.split("=", 2)
        URLDecoder.decode(parts(0), "UTF-8") -> URLDecoder.decode(parts.lift(1).getOrElse(""), "UTF-8")
      }.toMap
      requests.add(TokenRequest(exchange.getRequestMethod,
        Option(exchange.getRequestHeaders.getFirst("Authorization")), form))
      val response = """{"access_token":"test-token","token_type":"bearer","expires_in":3600}""".getBytes(UTF_8)
      exchange.getResponseHeaders.set("Content-Type", "application/json")
      exchange.sendResponseHeaders(200, response.length)
      try exchange.getResponseBody.write(response)
      finally exchange.close()
    })
    server.start()
    try test(s"http://127.0.0.1:${server.getAddress.getPort}/oauth2/token", requests)
    finally server.stop(0)
  }

  private def verifyJwt(request: TokenRequest, endpoint: String, kid: Option[String]): Unit = {
    request.method shouldBe "POST"
    request.authorization shouldBe None
    request.form("grant_type") shouldBe "client_credentials"
    request.form("scope") shouldBe "test-scope"
    request.form("client_assertion_type") shouldBe "urn:ietf:params:oauth:client-assertion-type:jwt-bearer"
    val parts = request.form("client_assertion").split("\\.")
    parts.length shouldBe 3
    val signature = Signature.getInstance("SHA256withRSA")
    signature.initVerify(keyPair.getPublic)
    signature.update(s"${parts(0)}.${parts(1)}".getBytes(US_ASCII))
    signature.verify(Base64.getUrlDecoder.decode(parts(2))) shouldBe true
    val header = ujson.read(new String(Base64.getUrlDecoder.decode(parts(0)), UTF_8))
    header("alg").str shouldBe "RS256"
    header.obj.get("kid").map(_.str) shouldBe kid
    val claims = ujson.read(new String(Base64.getUrlDecoder.decode(parts(1)), UTF_8))
    claims("iss").str shouldBe "test-client"
    claims("sub").str shouldBe "test-client"
    claims("aud").str shouldBe endpoint
    claims("exp").num should be > claims("iat").num
    claims("jti").str should not be empty
  }

  "HereAuth" should "mint and cache a token using a verifiable JWT from an inline key" in {
    withTokenServer { (endpoint, requests) =>
      val credentials = jwtCredentials(endpoint, inlineKey)
      HereAuth.createClientAuthorizationRequestProvider(credentials) shouldBe a[JwtClientAssertionProvider]
      val auth = new HereAuth(credentials)
      auth.getTokenEndpointUrl shouldBe endpoint
      auth.getUser shouldBe Some("test-user")
      auth.getToken shouldBe "test-token"
      auth.getToken shouldBe "test-token"
      requests.size() shouldBe 1
      verifyJwt(requests.get(0), endpoint, credentials.keyId)
    }
  }

  it should "mint a JWT token from a PKCS#8 PEM file with an explicit signing algorithm" in {
    val file = Files.createTempFile("here-test-private-key", ".pem")
    val pem = "-----BEGIN PRIVATE KEY-----\n" + inlineKey + "\n-----END PRIVATE KEY-----\n"
    try {
      Files.write(file, pem.getBytes(US_ASCII))
      withTokenServer { (endpoint, requests) =>
        val credentials = jwtCredentials(endpoint, file.toString).copy(signingAlgorithm = Some("RS256"))
        new HereAuth(credentials).getToken shouldBe "test-token"
        verifyJwt(requests.get(0), endpoint, credentials.keyId)
      }
    } finally Files.delete(file)
  }

  it should "mint a JWT token from HERE_CREDENTIALS_STRING without a key id" in {
    withTokenServer { (endpoint, requests) =>
      val text = Seq("here.auth.method=private_key_jwt", "here.client.id=test-client",
        s"here.token.endpoint.url=$endpoint", s"here.private.key=$inlineKey", "here.token.scope=test-scope")
        .mkString("\n")
      val credentials = Credentials.loadHereCredentials(Map.empty, Map("HERE_CREDENTIALS_STRING" -> text))
      new HereAuth(credentials).getToken shouldBe "test-token"
      verifyJwt(requests.get(0), endpoint, None)
    }
  }

  it should "load escaped inline PEM content from a credentials file" in {
    val file = Files.createTempFile("here-jwt-credentials", ".properties")
    try {
      withTokenServer { (endpoint, requests) =>
        val properties = new java.util.Properties()
        properties.setProperty("here.auth.method", "private_key_jwt")
        properties.setProperty("here.client.id", "test-client")
        properties.setProperty("here.token.endpoint.url", endpoint)
        properties.setProperty("here.token.scope", "test-scope")
        properties.setProperty("here.private.key",
          "-----BEGIN PRIVATE KEY-----\n" + inlineKey + "\n-----END PRIVATE KEY-----")
        val output = Files.newOutputStream(file)
        try properties.store(output, "Test credentials generated at runtime")
        finally output.close()
        val credentials = Credentials.loadHereCredentials(
          Map("hereCredentialsFile" -> file.toString), Map.empty)
        new HereAuth(credentials).getToken shouldBe "test-token"
        verifyJwt(requests.get(0), endpoint, None)
      }
    } finally Files.delete(file)
  }

  it should "preserve OAuth1-signed access-key authentication and scope" in {
    withTokenServer { (endpoint, requests) =>
      val credentials = HereAccountCredentials(None, "legacy-client", "test-access-key", "test-secret",
        endpoint, Some("legacy-scope"))
      HereAuth.createClientAuthorizationRequestProvider(credentials) shouldBe a[OAuth1ClientCredentialsProvider]
      val auth = new HereAuth(credentials)
      auth.getUser shouldBe None
      auth.getToken shouldBe "test-token"
      auth.getToken shouldBe "test-token"
      requests.size() shouldBe 1
      val request = requests.get(0)
      request.authorization.value should startWith("OAuth ")
      request.authorization.value should include("test-access-key")
      request.form("grant_type") shouldBe "client_credentials"
      request.form("scope") shouldBe "legacy-scope"
      request.form should not contain key("client_assertion")
    }
  }

  it should "reject invalid keys before contacting the token endpoint" in {
    withTokenServer { (endpoint, requests) =>
      intercept[IllegalArgumentException] {
        new HereAuth(jwtCredentials(endpoint, "MIIinvalid")).getToken
      }
      requests.size() shouldBe 0
    }
  }

  it should "generate a fresh signed assertion for each token exchange" in {
    withTokenServer { (endpoint, requests) =>
      val credentials = jwtCredentials(endpoint, inlineKey)
      new HereAuth(credentials).getToken shouldBe "test-token"
      new HereAuth(credentials).getToken shouldBe "test-token"
      requests.size() shouldBe 2
      verifyJwt(requests.get(0), endpoint, credentials.keyId)
      verifyJwt(requests.get(1), endpoint, credentials.keyId)
      requests.get(0).form("client_assertion") should not be requests.get(1).form("client_assertion")
    }
  }
}
