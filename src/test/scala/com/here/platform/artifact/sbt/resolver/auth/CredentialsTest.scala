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

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}

import com.here.platform.artifact.sbt.resolver.UnitSpec
import com.typesafe.config.{ConfigException, ConfigFactory}

class CredentialsTest extends UnitSpec {

  private val accessKeyProperties = Map(
    "here.client.id" -> "legacy-client",
    "here.access.key.id" -> "test-access-key",
    "here.access.key.secret" -> "test-secret",
    "here.token.endpoint.url" -> "https://account.api.here.com/oauth2/token")

  private val jwtProperties = Map(
    "here.auth.method" -> "private_key_jwt",
    "here.client.id" -> "jwt-client",
    "here.private.key" -> "/example/private-key.pem",
    "here.token.endpoint.url" -> "https://account.api.here.com/oauth2/token")

  private def parse(values: Map[String, String]): Credentials = {
    val properties = new java.util.Properties()
    values.foreach { case (key, value) => properties.setProperty(key, value) }
    Credentials.fromConfig(ConfigFactory.parseProperties(properties))
  }

  private def write(path: Path, values: Map[String, String]): Path = {
    Files.createDirectories(path.getParent)
    Files.write(path, values.map { case (key, value) => s"$key=$value" }.mkString("\n").getBytes(UTF_8))
  }

  private def withDirectory(test: Path => Unit): Unit = {
    val directory = Files.createTempDirectory("here-credentials-test")
    try test(directory)
    finally {
      val paths = Files.walk(directory)
      try {
        val iterator = paths.iterator()
        var all = List.empty[Path]
        while (iterator.hasNext) all = iterator.next() :: all
        all.foreach(Files.delete)
      } finally paths.close()
    }
  }

  "Credentials" should "retain legacy access-key credentials and optional metadata" in {
    parse(accessKeyProperties ++ Map("here.user.id" -> "user", "here.token.scope" -> "scope")) shouldBe
      HereAccountCredentials(Some("user"), "legacy-client", "test-access-key", "test-secret",
        accessKeyProperties("here.token.endpoint.url"), Some("scope"))
  }

  it should "load JWT credentials without requiring access keys or a user id" in {
    parse(jwtProperties) shouldBe HerePrivateKeyJwtCredentials(None, "jwt-client",
      "/example/private-key.pem", jwtProperties("here.token.endpoint.url"), None, None, None)
  }

  it should "retain the optional JWT properties" in {
    val credentials = parse(jwtProperties ++ Map(
      "here.user.id" -> "user", "here.token.scope" -> "scope",
      "here.key.id" -> "kid", "here.signing.algorithm" -> "RS256"))
      .asInstanceOf[HerePrivateKeyJwtCredentials]
    credentials.userId shouldBe Some("user")
    credentials.scope shouldBe Some("scope")
    credentials.keyId shouldBe Some("kid")
    credentials.signingAlgorithm shouldBe Some("RS256")
  }

  it should "choose JWT when access-key properties are also present" in {
    parse(accessKeyProperties ++ jwtProperties) shouldBe a[HerePrivateKeyJwtCredentials]
  }

  it should "use access keys for other auth-method values, like Maven Wagon" in {
    parse(accessKeyProperties + ("here.auth.method" -> "oauth1")) shouldBe a[HereAccountCredentials]
  }

  for ((method, values, required) <- Seq(
    ("access key", accessKeyProperties, Seq("here.client.id", "here.access.key.id",
      "here.access.key.secret", "here.token.endpoint.url")),
    ("JWT", jwtProperties, Seq("here.client.id", "here.private.key", "here.token.endpoint.url")))) {
    for (key <- required) {
      it should s"report missing or blank $key for $method credentials" in {
        for (invalid <- Seq(values - key, values + (key -> ""), values + (key -> "   "))) {
          val error = intercept[IllegalArgumentException](parse(invalid))
          error.getMessage shouldBe s"Invalid HERE credentials: missing required property $key."
        }
      }
    }
  }

  it should "prioritize the system property over environment sources and the default file" in {
    withDirectory { home =>
      write(home.resolve(".here/credentials.properties"), accessKeyProperties)
      val explicit = write(home.resolve("explicit.properties"), jwtProperties)
      val environment = write(home.resolve("environment.properties"), accessKeyProperties)
      Credentials.loadHereCredentials(
        Map("user.home" -> home.toString, "hereCredentialsFile" -> explicit.toString),
        Map("HERE_CREDENTIALS_FILE" -> environment.toString, "HERE_CREDENTIALS_STRING" -> "invalid")) shouldBe
        parse(jwtProperties)
    }
  }

  it should "prioritize the environment file over the string and default file" in {
    withDirectory { home =>
      write(home.resolve(".here/credentials.properties"), accessKeyProperties)
      val file = write(home.resolve("jwt.properties"), jwtProperties)
      Credentials.loadHereCredentials(Map("user.home" -> home.toString),
        Map("HERE_CREDENTIALS_FILE" -> file.toString, "HERE_CREDENTIALS_STRING" -> "invalid")) shouldBe
        parse(jwtProperties)
    }
  }

  it should "read an environment string before the default file and ignore empty selectors" in {
    withDirectory { home =>
      write(home.resolve(".here/credentials.properties"), accessKeyProperties)
      val text = jwtProperties.map { case (key, value) => s"$key=$value" }.mkString("\n")
      Credentials.loadHereCredentials(Map("user.home" -> home.toString, "hereCredentialsFile" -> ""),
        Map("HERE_CREDENTIALS_FILE" -> "", "HERE_CREDENTIALS_STRING" -> text)) shouldBe parse(jwtProperties)
    }
  }

  it should "read the default file when no override is present" in {
    withDirectory { home =>
      write(home.resolve(".here/credentials.properties"), accessKeyProperties)
      Credentials.loadHereCredentials(Map("user.home" -> home.toString), Map.empty) shouldBe
        parse(accessKeyProperties)
    }
  }

  it should "fail for an explicit missing file instead of using a different identity" in {
    withDirectory { home =>
      write(home.resolve(".here/credentials.properties"), accessKeyProperties)
      intercept[ConfigException.IO] {
        Credentials.loadHereCredentials(Map("user.home" -> home.toString,
          "hereCredentialsFile" -> home.resolve("missing.properties").toString), Map.empty)
      }
    }
  }

  it should "not merge incomplete JWT credentials with a default access-key file" in {
    withDirectory { home =>
      write(home.resolve(".here/credentials.properties"), accessKeyProperties)
      val file = write(home.resolve("incomplete.properties"), jwtProperties - "here.private.key")
      intercept[IllegalArgumentException] {
        Credentials.loadHereCredentials(Map("user.home" -> home.toString,
          "hereCredentialsFile" -> file.toString), Map.empty)
      }.getMessage should include("here.private.key")
    }
  }
}
