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

import java.io.StringReader
import java.nio.file.Paths

import com.typesafe.config.{Config, ConfigFactory, ConfigParseOptions, ConfigSyntax}

sealed trait Credentials {
  def userId: Option[String]
  def clientId: String
  def tokenEndpointUrl: String
  def scope: Option[String]
}

final case class HereAccountCredentials(
    userId: Option[String],
    clientId: String,
    accessKeyId: String,
    accessKeySecret: String,
    tokenEndpointUrl: String,
    scope: Option[String]
) extends Credentials

final case class HerePrivateKeyJwtCredentials(
    userId: Option[String],
    clientId: String,
    privateKey: String,
    tokenEndpointUrl: String,
    scope: Option[String],
    keyId: Option[String],
    signingAlgorithm: Option[String]
) extends Credentials

object Credentials {

  private val parseOptions =
    ConfigParseOptions.defaults().setSyntax(ConfigSyntax.PROPERTIES).setAllowMissing(false)

  def loadHereCredentials(): Credentials =
    loadHereCredentials(sys.props.toMap, sys.env)

  private[auth] def loadHereCredentials(
      systemProperties: Map[String, String],
      environment: Map[String, String]
  ): Credentials = {
    val explicitPath = systemProperties.get("hereCredentialsFile").filter(_.nonEmpty)
      .orElse(environment.get("HERE_CREDENTIALS_FILE").filter(_.nonEmpty))

    val config = explicitPath match {
      case Some(path) => ConfigFactory.parseFile(Paths.get(path).toFile, parseOptions)
      case None =>
        environment.get("HERE_CREDENTIALS_STRING").filter(_.nonEmpty) match {
          case Some(value) => ConfigFactory.parseReader(new StringReader(value), parseOptions)
          case None =>
            val defaultPath = Paths.get(systemProperties("user.home"), ".here", "credentials.properties")
            ConfigFactory.parseFile(defaultPath.toFile, parseOptions)
        }
    }
    fromConfig(config)
  }

  private[auth] def fromConfig(config: Config): Credentials = {
    def optional(key: String): Option[String] =
      if (config.hasPath(key)) Some(config.getString(key)) else None

    def required(key: String): String =
      optional(key).filter(_.trim.nonEmpty).getOrElse {
        throw new IllegalArgumentException(s"Invalid HERE credentials: missing required property $key.")
      }

    val tokenEndpointUrl = required("here.token.endpoint.url")
    val clientId = required("here.client.id")
    val userId = optional("here.user.id")
    val scope = optional("here.token.scope")

    optional("here.auth.method") match {
      case Some("private_key_jwt") =>
        HerePrivateKeyJwtCredentials(
          userId, clientId, required("here.private.key"), tokenEndpointUrl, scope,
          optional("here.key.id"), optional("here.signing.algorithm"))
      case _ =>
        HereAccountCredentials(
          userId, clientId, required("here.access.key.id"), required("here.access.key.secret"),
          tokenEndpointUrl, scope)
    }
  }
}
