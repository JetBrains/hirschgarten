package org.jetbrains.bazel.protobuf.workspace.impl

import com.intellij.platform.workspace.storage.ConnectionId
import com.intellij.platform.workspace.storage.WorkspaceEntityInternalApi
import com.intellij.platform.workspace.storage.metadata.impl.MetadataStorageBase
import com.intellij.platform.workspace.storage.metadata.model.EntityMetadata
import com.intellij.platform.workspace.storage.metadata.model.FinalClassMetadata
import com.intellij.platform.workspace.storage.metadata.model.OwnPropertyMetadata
import com.intellij.platform.workspace.storage.metadata.model.StorageTypeMetadata
import com.intellij.platform.workspace.storage.metadata.model.ValueTypeMetadata

@OptIn(WorkspaceEntityInternalApi::class)
internal object MetadataStorageImpl : MetadataStorageBase() {
  override fun initializeMetadata() {
    val primitiveTypeStringNotNullable = ValueTypeMetadata.SimpleType.PrimitiveType(isNullable = false, type = "String")
    val primitiveTypeListNotNullable = ValueTypeMetadata.SimpleType.PrimitiveType(isNullable = false, type = "List")
    val primitiveTypeStringNullable = ValueTypeMetadata.SimpleType.PrimitiveType(isNullable = true, type = "String")
    val primitiveTypeBooleanNotNullable = ValueTypeMetadata.SimpleType.PrimitiveType(isNullable = false, type = "Boolean")
    var typeMetadata: StorageTypeMetadata
    typeMetadata = FinalClassMetadata.ClassMetadata(
      fqName = "org.jetbrains.bazel.protobuf.workspace.BazelProtoTargetId",
      properties = listOf(
        OwnPropertyMetadata(
          isComputable = false,
          isKey = false,
          isOpen = false,
          name = "presentableName",
          valueType = primitiveTypeStringNotNullable,
          withDefault = false,
        ),
        OwnPropertyMetadata(
          isComputable = false,
          isKey = false,
          isOpen = false,
          name = "targetKey",
          valueType = ValueTypeMetadata.SimpleType.CustomType(
            isNullable = false,
            typeMetadata = FinalClassMetadata.ClassMetadata(
              fqName = "org.jetbrains.bazel.workspacemodel.entities.WorkspaceModelTargetKey",
              properties = listOf(
                OwnPropertyMetadata(
                  isComputable = false,
                  isKey = false,
                  isOpen = false,
                  name = "aspectIds",
                  valueType = ValueTypeMetadata.ParameterizedType(
                    generics = listOf(
                      primitiveTypeStringNotNullable,
                    ),
                    primitive = primitiveTypeListNotNullable,
                  ),
                  withDefault = false,
                ),
                OwnPropertyMetadata(
                  isComputable = false,
                  isKey = false,
                  isOpen = false,
                  name = "configuration",
                  valueType = primitiveTypeStringNullable,
                  withDefault = false,
                ),
                OwnPropertyMetadata(
                  isComputable = false,
                  isKey = false,
                  isOpen = false,
                  name = "label",
                  valueType = primitiveTypeStringNotNullable,
                  withDefault = false,
                ),
              ),
              supertypes = listOf(),
            ),
          ),
          withDefault = false,
        ),
      ),
      supertypes = listOf("com.intellij.platform.workspace.storage.SymbolicEntityId"),
    )
    addMetadata(typeMetadata)
    typeMetadata = EntityMetadata(
      fqName = "org.jetbrains.bazel.protobuf.workspace.BazelProtoSourceEntity",
      entityDataFqName = "org.jetbrains.bazel.protobuf.workspace.impl.BazelProtoSourceEntityData",
      supertypes = listOf("com.intellij.platform.workspace.storage.WorkspaceEntity"),
      properties = listOf(
        OwnPropertyMetadata(
          isComputable = false,
          isKey = false,
          isOpen = false,
          name = "entitySource",
          valueType = ValueTypeMetadata.SimpleType.CustomType(
            isNullable = false,
            typeMetadata = FinalClassMetadata.KnownClass(
              fqName = "com.intellij.platform.workspace.storage.EntitySource",
            ),
          ),
          withDefault = false,
        ),
        OwnPropertyMetadata(
          isComputable = false,
          isKey = false,
          isOpen = false,
          name = "target",
          valueType = ValueTypeMetadata.EntityReference(
            connectionType = ConnectionId.ConnectionType.ONE_TO_MANY,
            entityFqName = "org.jetbrains.bazel.protobuf.workspace.BazelProtoTargetEntity",
            isChild = false,
            isNullable = false,
          ),
          withDefault = false,
        ),
        OwnPropertyMetadata(
          isComputable = false,
          isKey = false,
          isOpen = false,
          name = "importPath",
          valueType = primitiveTypeStringNotNullable,
          withDefault = false,
        ),
        OwnPropertyMetadata(
          isComputable = false,
          isKey = false,
          isOpen = false,
          name = "file",
          valueType = ValueTypeMetadata.SimpleType.CustomType(
            isNullable = false,
            typeMetadata = FinalClassMetadata.KnownClass(
              fqName = "com.intellij.platform.workspace.storage.url.VirtualFileUrl",
            ),
          ),
          withDefault = false,
        ),
        OwnPropertyMetadata(
          isComputable = false,
          isKey = false,
          isOpen = false,
          name = "isSource",
          valueType = primitiveTypeBooleanNotNullable,
          withDefault = false,
        ),
        OwnPropertyMetadata(
          isComputable = false,
          isKey = false,
          isOpen = false,
          name = "isExternal",
          valueType = primitiveTypeBooleanNotNullable,
          withDefault = false,
        ),
      ),
      extProperties = listOf(),
      isAbstract = false,
    )
    addMetadata(typeMetadata)
    typeMetadata = EntityMetadata(
      fqName = "org.jetbrains.bazel.protobuf.workspace.BazelProtoTargetEntity",
      entityDataFqName = "org.jetbrains.bazel.protobuf.workspace.impl.BazelProtoTargetEntityData",
      supertypes = listOf(
        "com.intellij.platform.workspace.storage.WorkspaceEntity",
        "com.intellij.platform.workspace.storage.WorkspaceEntityWithSymbolicId",
      ),
      properties = listOf(
        OwnPropertyMetadata(
          isComputable = false,
          isKey = false,
          isOpen = false,
          name = "entitySource",
          valueType = ValueTypeMetadata.SimpleType.CustomType(
            isNullable = false,
            typeMetadata = FinalClassMetadata.KnownClass(
              fqName = "com.intellij.platform.workspace.storage.EntitySource",
            ),
          ),
          withDefault = false,
        ),
        OwnPropertyMetadata(
          isComputable = true,
          isKey = false,
          isOpen = false,
          name = "symbolicId",
          valueType = ValueTypeMetadata.SimpleType.CustomType(
            isNullable = false,
            typeMetadata = FinalClassMetadata.ClassMetadata(
              fqName = "org.jetbrains.bazel.protobuf.workspace.BazelProtoTargetId",
              properties = listOf(
                OwnPropertyMetadata(
                  isComputable = false,
                  isKey = false,
                  isOpen = false,
                  name = "presentableName",
                  valueType = primitiveTypeStringNotNullable,
                  withDefault = false,
                ),
                OwnPropertyMetadata(
                  isComputable = false,
                  isKey = false,
                  isOpen = false,
                  name = "targetKey",
                  valueType = ValueTypeMetadata.SimpleType.CustomType(
                    isNullable = false,
                    typeMetadata = FinalClassMetadata.ClassMetadata(
                      fqName = "org.jetbrains.bazel.workspacemodel.entities.WorkspaceModelTargetKey",
                      properties = listOf(
                        OwnPropertyMetadata(
                          isComputable = false,
                          isKey = false,
                          isOpen = false,
                          name = "aspectIds",
                          valueType = ValueTypeMetadata.ParameterizedType(
                            generics = listOf(
                              primitiveTypeStringNotNullable,
                            ),
                            primitive = primitiveTypeListNotNullable,
                          ),
                          withDefault = false,
                        ),
                        OwnPropertyMetadata(
                          isComputable = false,
                          isKey = false,
                          isOpen = false,
                          name = "configuration",
                          valueType = primitiveTypeStringNullable,
                          withDefault = false,
                        ),
                        OwnPropertyMetadata(
                          isComputable = false,
                          isKey = false,
                          isOpen = false,
                          name = "label",
                          valueType = primitiveTypeStringNotNullable,
                          withDefault = false,
                        ),
                      ),
                      supertypes = listOf(),
                    ),
                  ),
                  withDefault = false,
                ),
              ),
              supertypes = listOf(
                "com.intellij.platform.workspace.storage.SymbolicEntityId",
              ),
            ),
          ),
          withDefault = false,
        ),
        OwnPropertyMetadata(
          isComputable = false,
          isKey = false,
          isOpen = false,
          name = "_targetKey",
          valueType = ValueTypeMetadata.SimpleType.CustomType(
            isNullable = false,
            typeMetadata = FinalClassMetadata.ClassMetadata(
              fqName = "org.jetbrains.bazel.workspacemodel.entities.WorkspaceModelTargetKey",
              properties = listOf(
                OwnPropertyMetadata(
                  isComputable = false,
                  isKey = false,
                  isOpen = false,
                  name = "aspectIds",
                  valueType = ValueTypeMetadata.ParameterizedType(
                    generics = listOf(
                      primitiveTypeStringNotNullable,
                    ),
                    primitive = primitiveTypeListNotNullable,
                  ),
                  withDefault = false,
                ),
                OwnPropertyMetadata(
                  isComputable = false,
                  isKey = false,
                  isOpen = false,
                  name = "configuration",
                  valueType = primitiveTypeStringNullable,
                  withDefault = false,
                ),
                OwnPropertyMetadata(
                  isComputable = false,
                  isKey = false,
                  isOpen = false,
                  name = "label",
                  valueType = primitiveTypeStringNotNullable,
                  withDefault = false,
                ),
              ),
              supertypes = listOf(),
            ),
          ),
          withDefault = false,
        ),
        OwnPropertyMetadata(
          isComputable = false,
          isKey = false,
          isOpen = false,
          name = "dependencies",
          valueType = ValueTypeMetadata.ParameterizedType(
            generics = listOf(
              ValueTypeMetadata.SimpleType.CustomType(
                isNullable = false,
                typeMetadata = FinalClassMetadata.ClassMetadata(
                  fqName = "org.jetbrains.bazel.protobuf.workspace.BazelProtoTargetId",
                  properties = listOf(
                    OwnPropertyMetadata(
                      isComputable = false,
                      isKey = false,
                      isOpen = false,
                      name = "presentableName",
                      valueType = primitiveTypeStringNotNullable,
                      withDefault = false,
                    ),
                    OwnPropertyMetadata(
                      isComputable = false,
                      isKey = false,
                      isOpen = false,
                      name = "targetKey",
                      valueType = ValueTypeMetadata.SimpleType.CustomType(
                        isNullable = false,
                        typeMetadata = FinalClassMetadata.ClassMetadata(
                          fqName = "org.jetbrains.bazel.workspacemodel.entities.WorkspaceModelTargetKey",
                          properties = listOf(
                            OwnPropertyMetadata(
                              isComputable = false,
                              isKey = false,
                              isOpen = false,
                              name = "aspectIds",
                              valueType = ValueTypeMetadata.ParameterizedType(
                                generics = listOf(
                                  primitiveTypeStringNotNullable,
                                ),
                                primitive = primitiveTypeListNotNullable,
                              ),
                              withDefault = false,
                            ),
                            OwnPropertyMetadata(
                              isComputable = false,
                              isKey = false,
                              isOpen = false,
                              name = "configuration",
                              valueType = primitiveTypeStringNullable,
                              withDefault = false,
                            ),
                            OwnPropertyMetadata(
                              isComputable = false,
                              isKey = false,
                              isOpen = false,
                              name = "label",
                              valueType = primitiveTypeStringNotNullable,
                              withDefault = false,
                            ),
                          ),
                          supertypes = listOf(),
                        ),
                      ),
                      withDefault = false,
                    ),
                  ),
                  supertypes = listOf("com.intellij.platform.workspace.storage.SymbolicEntityId"),
                ),
              ),
            ),
            primitive = primitiveTypeListNotNullable,
          ),
          withDefault = false,
        ),
        OwnPropertyMetadata(
          isComputable = false,
          isKey = false,
          isOpen = false,
          name = "sources",
          valueType = ValueTypeMetadata.EntityReference(
            connectionType = ConnectionId.ConnectionType.ONE_TO_MANY,
            entityFqName = "org.jetbrains.bazel.protobuf.workspace.BazelProtoSourceEntity",
            isChild = true,
            isNullable = false,
          ),
          withDefault = false,
        ),
      ),
      extProperties = listOf(),
      isAbstract = false,
    )
    addMetadata(typeMetadata)
  }

  override fun initializeMetadataHash() {
    addMetadataHash(typeFqn = "org.jetbrains.bazel.protobuf.workspace.BazelProtoSourceEntity", metadataHash = -1264581712)
    addMetadataHash(typeFqn = "org.jetbrains.bazel.protobuf.workspace.BazelProtoTargetEntity", metadataHash = -1726536119)
    addMetadataHash(typeFqn = "org.jetbrains.bazel.protobuf.workspace.BazelProtoTargetId", metadataHash = 885077707)
    addMetadataHash(typeFqn = "org.jetbrains.bazel.workspacemodel.entities.WorkspaceModelTargetKey", metadataHash = -2063063629)
    addMetadataHash(typeFqn = "com.intellij.platform.workspace.storage.SymbolicEntityId", metadataHash = -219444237)
  }
}
