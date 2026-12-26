/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.server.editor

import java.io.File
import org.eclipse.jdt.internal.compiler.lookup.FieldBinding
import org.eclipse.jdt.internal.compiler.lookup.MethodBinding
import org.eclipse.jdt.internal.compiler.lookup.ReferenceBinding
import org.eclipse.jdt.internal.compiler.lookup.TypeBinding

/**
 * Generates Java completion items for the current cursor context using ECJ bindings from
 * [JavaSourceContext] and package/class names from [ClasspathClassIndex] (zero hardcoded snippets).
 */
object JavaCompletionProvider {

    private val JAVA_KEYWORDS = listOf(
        "public", "private", "protected", "class", "interface", "extends", "implements",
        "static", "final", "void", "return", "if", "else", "for", "while", "switch",
        "case", "break", "continue", "new", "try", "catch", "finally", "throw", "throws",
        "import", "package", "this", "super", "true", "false", "null", "boolean",
        "int", "double", "float", "long", "String"
    )

    private val IMPORT_LINE_REGEX = Regex("""^\s*import\s+(?:static\s+)?([A-Za-z0-9_.*]*)$""")
    private val MEMBER_ACCESS_REGEX = Regex(
        """([A-Za-z_][A-Za-z0-9_]*(?:\s*\([^)]*\))?(?:\s*\.\s*[A-Za-z_][A-Za-z0-9_]*(?:\s*\([^)]*\))?)*)\.\s*([A-Za-z0-9_]*)$"""
    )
    private val NEW_EXPR_REGEX = Regex("""\bnew\s+([A-Za-z0-9_]*)$""")
    private val IDENT_REGEX = Regex("""([A-Za-z_][A-Za-z0-9_]*)$""")

    fun complete(
        content: String,
        line: Int,
        column: Int,
        workspaceDir: File? = null,
        filePath: String = "EditorBuffer.java"
    ): List<EditorCompletionItem> {
        val offset = lineColToOffset(content, line, column)
        val beforeCursor = content.substring(0, offset)
        val lineStart = beforeCursor.lastIndexOf('\n').let { if (it < 0) 0 else it + 1 }
        val currentLine = beforeCursor.substring(lineStart)

        IMPORT_LINE_REGEX.find(currentLine)?.let {
            return completeImport(it.groupValues[1])
        }

        val memberMatch = MEMBER_ACCESS_REGEX.find(currentLine)
        val newMatch = if (memberMatch == null) NEW_EXPR_REGEX.find(currentLine) else null
        val identMatch = if (memberMatch == null && newMatch == null) IDENT_REGEX.find(currentLine) else null

        val matchToBlank = memberMatch ?: newMatch ?: identMatch
        val sanitized = if (matchToBlank != null) {
            // Blank out incomplete token at cursor so ECJ parses and binds the enclosing class/locals cleanly
            val matchStart = lineStart + matchToBlank.range.first
            val matchEnd = lineStart + matchToBlank.range.last + 1
            content.substring(0, matchStart) + " ".repeat(matchEnd - matchStart) + content.substring(matchEnd)
        } else {
            content
        }

        val parsed = JavaSourceContext.parse(sanitized, offset, workspaceDir, filePath)

        memberMatch?.let { match ->
            val resolved = JavaSourceContext.resolveExpressionType(match.groupValues[1], parsed)
            if (resolved != null) {
                return completeMembers(resolved.binding, resolved.isStatic, match.groupValues[2], parsed)
            }
        }

        newMatch?.let { match ->
            return completeClasses(match.groupValues[1], parsed, asConstructor = true, workspaceDir = workspaceDir)
        }

        val prefix = identMatch?.groupValues?.get(1).orEmpty()
        return completeGeneral(prefix, parsed, workspaceDir)
    }

    private fun completeImport(typed: String): List<EditorCompletionItem> {
        val items = LinkedHashMap<String, EditorCompletionItem>()
        val lastDot = typed.lastIndexOf('.')
        val pkgPrefix = if (lastDot >= 0) typed.substring(0, lastDot) else ""
        val memberPrefix = if (lastDot >= 0) typed.substring(lastDot + 1) else typed

        for (cls in ClasspathClassIndex.classesInPackage(pkgPrefix)) {
            if (cls.startsWith(memberPrefix, ignoreCase = true)) {
                items[cls] = EditorCompletionItem(
                    label = cls,
                    kind = "class",
                    detail = pkgPrefix,
                    sortText = "0_$cls"
                )
            }
        }

        for (subPkg in ClasspathClassIndex.subPackagesOf(pkgPrefix, memberPrefix)) {
            items["pkg:$subPkg"] = EditorCompletionItem(
                label = subPkg,
                kind = "module",
                detail = "package",
                sortText = "1_$subPkg"
            )
        }

        return items.values.take(60)
    }

    private fun completeMembers(
        binding: TypeBinding,
        isStatic: Boolean,
        prefix: String,
        parsed: JavaSourceContext.ParsedFile
    ): List<EditorCompletionItem> {
        val items = LinkedHashMap<String, EditorCompletionItem>()

        if (!isStatic && binding.isArrayType && "length".startsWith(prefix, ignoreCase = true)) {
            items["f:length"] = EditorCompletionItem(
                label = "length",
                kind = "field",
                detail = "int",
                sortText = "0_length"
            )
        }

        val ref = binding as? ReferenceBinding ?: return items.values.toList()
        val hierarchy = collectHierarchy(ref)

        val seenFields = HashSet<String>()
        for (owner in hierarchy) {
            val ownerName = String(owner.shortReadableName())
            for (field: FieldBinding in runCatching { owner.fields() }.getOrNull().orEmpty()) {
                if (field.isSynthetic || field.isStatic != isStatic) continue
                if (!isMemberVisible(field.isPublic, field.isProtected, field.isPrivate, owner, parsed, fromHierarchy = false)) continue
                val fName = String(field.name)
                if (!fName.startsWith(prefix, ignoreCase = true) || !seenFields.add(fName)) continue

                items["f:$fName"] = EditorCompletionItem(
                    label = fName,
                    kind = if (field.isStatic && field.isFinal) "constant" else "field",
                    detail = "${String(field.type.shortReadableName())} ($ownerName)",
                    sortText = "0_$fName"
                )
            }
        }

        val methodsBySig = LinkedHashMap<String, MethodBinding>()
        for (owner in hierarchy) {
            for (method: MethodBinding in runCatching { owner.methods() }.getOrNull().orEmpty()) {
                if (method.isConstructor || method.isBridge || method.isSynthetic || method.isStatic != isStatic) continue
                if (!isMemberVisible(method.isPublic, method.isProtected, method.isPrivate, owner, parsed, fromHierarchy = false)) continue
                val mName = String(method.selector)
                if (!mName.startsWith(prefix, ignoreCase = true)) continue

                val sig = methodSignature(method)
                methodsBySig.putIfAbsent(sig, method)
            }
        }

        for ((sig, method) in methodsBySig) {
            items["m:$sig"] = methodToCompletionItem(method, sig)
        }

        return items.values.sortedBy { it.sortText }.take(80)
    }

    private fun completeClasses(
        prefix: String,
        parsed: JavaSourceContext.ParsedFile,
        asConstructor: Boolean,
        workspaceDir: File? = null
    ): List<EditorCompletionItem> {
        val items = LinkedHashMap<String, EditorCompletionItem>()

        // Inner classes of enclosing type hierarchy (e.g. Pose)
        var curOuter: ReferenceBinding? = parsed.typeBinding
        while (curOuter != null) {
            for (member in curOuter.memberTypes().orEmpty()) {
                val simple = String(member.sourceName())
                if (!simple.startsWith(prefix, ignoreCase = true)) continue
                val fqn = String(member.readableName())
                items[fqn] = classToCompletionItem(simple, fqn, asConstructor, sortGroup = "0", parsed = parsed)
            }
            curOuter = curOuter.enclosingType()
        }

        val candidates = LinkedHashSet<String>()
        candidates.addAll(parsed.imports)
        for (pkg in parsed.wildcardPackages) {
            ClasspathClassIndex.classesInPackage(pkg).forEach { cls -> candidates.add("$pkg.$cls") }
        }
        if (parsed.packageName.isNotEmpty()) {
            ClasspathClassIndex.classesInPackage(parsed.packageName).forEach { cls -> candidates.add("${parsed.packageName}.$cls") }
        }
        for (pkg in ClasspathClassIndex.COMMON_PACKAGES) {
            ClasspathClassIndex.classesInPackage(pkg).forEach { cls -> candidates.add("$pkg.$cls") }
        }

        for (fqn in candidates) {
            val simple = fqn.substringAfterLast('.')
            if (!simple.startsWith(prefix, ignoreCase = true)) continue
            items.putIfAbsent(fqn, classToCompletionItem(simple, fqn, asConstructor, sortGroup = "0", parsed = parsed))
        }

        if (prefix.isNotEmpty()) {
            for ((simple, fqn) in ClasspathClassIndex.findWorkspaceClasses(workspaceDir)) {
                if (simple.startsWith(prefix, ignoreCase = true)) {
                    items.putIfAbsent(fqn, classToCompletionItem(simple, fqn, asConstructor, sortGroup = "0", parsed = parsed))
                }
            }
            for ((simple, fqn) in ClasspathClassIndex.findClasses(prefix)) {
                items.putIfAbsent(fqn, classToCompletionItem(simple, fqn, asConstructor, sortGroup = "1", parsed = parsed))
            }
        }

        return items.values.sortedBy { it.sortText }.take(50)
    }

    private fun completeGeneral(
        prefix: String,
        parsed: JavaSourceContext.ParsedFile,
        workspaceDir: File? = null
    ): List<EditorCompletionItem> {
        val items = LinkedHashMap<String, EditorCompletionItem>()

        for ((name, typeBinding) in parsed.variables) {
            if (name.startsWith(prefix, ignoreCase = true)) {
                items["v:$name"] = EditorCompletionItem(
                    label = name,
                    kind = "variable",
                    detail = String(typeBinding.shortReadableName()),
                    sortText = "0_$name"
                )
            }
        }

        // Methods accessible in the current class and its supertypes (including package-private and static)
        val selfOrSuper = parsed.typeBinding ?: parsed.superBinding
        val methodsBySig = LinkedHashMap<String, MethodBinding>()
        selfOrSuper?.let { rootRef ->
            for (owner in collectHierarchy(rootRef)) {
                if (String(owner.readableName()) == "java.lang.Object") continue
                for (m in runCatching { owner.methods() }.getOrNull().orEmpty()) {
                    if (m.isConstructor || m.isBridge || m.isSynthetic) continue
                    if (!isMemberVisible(m.isPublic, m.isProtected, m.isPrivate, owner, parsed, fromHierarchy = true)) continue
                    val mName = String(m.selector)
                    if (!mName.startsWith(prefix, ignoreCase = true)) continue
                    methodsBySig.putIfAbsent(methodSignature(m), m)
                }
            }
        }
        for ((sig, method) in methodsBySig) {
            items["sm:$sig"] = methodToCompletionItem(method, sig)
        }

        // Overridable methods from superclass/interfaces (dynamic from ECJ, not hardcoded)
        parsed.superBinding?.let { superRef ->
            val seenOverrides = HashSet<String>()
            for (owner in collectHierarchy(superRef)) {
                if (String(owner.readableName()) == "java.lang.Object") continue
                val ownerName = String(owner.shortReadableName())
                for (m in runCatching { owner.methods() }.getOrNull().orEmpty()) {
                    if (m.isConstructor || m.isStatic || m.isFinal || m.isPrivate || m.isBridge || m.isSynthetic) continue
                    val mName = String(m.selector)
                    if (!mName.startsWith(prefix, ignoreCase = true)) continue
                    val sig = methodSignature(m)
                    if (!seenOverrides.add(sig)) continue
                    items["ov:$sig"] = overrideToCompletionItem(m, ownerName)
                }
            }
        }

        for (item in completeClasses(prefix, parsed, asConstructor = false, workspaceDir = workspaceDir)) {
            items.putIfAbsent("c:${item.detail}", item.copy(sortText = "2_${item.label}"))
        }

        for (kw in JAVA_KEYWORDS) {
            if (kw.startsWith(prefix, ignoreCase = true)) {
                items["kw:$kw"] = EditorCompletionItem(
                    label = kw,
                    kind = "keyword",
                    detail = "keyword",
                    sortText = "3_$kw"
                )
            }
        }

        return items.values.sortedBy { it.sortText }.take(80)
    }

    private fun isMemberVisible(
        isPublic: Boolean,
        isProtected: Boolean,
        isPrivate: Boolean,
        owner: ReferenceBinding,
        parsed: JavaSourceContext.ParsedFile,
        fromHierarchy: Boolean
    ): Boolean {
        if (isPublic) return true
        if (owner == parsed.typeBinding) return true
        if (isPrivate) return false
        if (fromHierarchy && isProtected) return true
        val ownerPkg = owner.getPackage()?.readableName()?.let(::String)
        return ownerPkg == parsed.packageName
    }

    private fun methodSignature(method: MethodBinding): String {
        val mName = String(method.selector)
        val params = method.parameters.orEmpty()
        return "$mName(${params.joinToString(",") { String(it.shortReadableName()) }})"
    }

    private fun methodToCompletionItem(method: MethodBinding, sig: String): EditorCompletionItem {
        val mName = String(method.selector)
        val params = method.parameters.orEmpty()
        val pNames = method.parameterNames
        val snippetArgs = params.mapIndexed { idx, paramType ->
            val pName = if (pNames != null && idx < pNames.size && pNames[idx].isNotEmpty()) {
                String(pNames[idx])
            } else {
                String(paramType.shortReadableName()).substringBefore('<').replaceFirstChar { it.lowercase() }
            }
            "\${${idx + 1}:$pName}"
        }
        val insertText = if (params.isEmpty()) "$mName()" else "$mName(${snippetArgs.joinToString(", ")})"
        val declaringName = String(method.declaringClass.shortReadableName())
        val isObjectMethod = String(method.declaringClass.readableName()) == "java.lang.Object"

        return EditorCompletionItem(
            label = sig,
            kind = "method",
            detail = "${String(method.returnType.shortReadableName())} — $declaringName",
            insertText = insertText,
            isSnippet = params.isNotEmpty(),
            sortText = "${if (isObjectMethod) "3" else "1"}_$sig"
        )
    }

    private fun overrideToCompletionItem(method: MethodBinding, ownerName: String): EditorCompletionItem {
        val mName = String(method.selector)
        val params = method.parameters.orEmpty()
        val pNames = method.parameterNames
        val paramDecls = params.mapIndexed { idx, paramType ->
            val pType = String(paramType.shortReadableName())
            val pName = if (pNames != null && idx < pNames.size && pNames[idx].isNotEmpty()) {
                String(pNames[idx])
            } else {
                pType.substringBefore('<').replaceFirstChar { it.lowercase() } + (if (params.size > 1) idx + 1 else "")
            }
            "$pType $pName"
        }.joinToString(", ")
        val retType = String(method.returnType.shortReadableName())
        val visibility = if (method.isPublic) "public" else "protected"
        val bodyPlaceholder = if (retType == "void") "\${1}" else "\${1:return null;}"
        return EditorCompletionItem(
            label = "$mName (override)",
            kind = "snippet",
            detail = "Override $ownerName.$mName($paramDecls)",
            insertText = "@Override\n$visibility $retType $mName($paramDecls) {\n\t$bodyPlaceholder\n}",
            isSnippet = true,
            sortText = "1_ov_$mName"
        )
    }

    private fun classToCompletionItem(
        simple: String,
        fqn: String,
        asConstructor: Boolean,
        sortGroup: String,
        parsed: JavaSourceContext.ParsedFile? = null
    ): EditorCompletionItem {
        val (importLine, importText) = if (parsed != null && needsImport(fqn, parsed)) {
            val prefixNl = if (!parsed.hasImports && parsed.packageName.isNotEmpty()) "\n" else ""
            parsed.importInsertLine to "${prefixNl}import $fqn;\n"
        } else {
            null to null
        }
        return EditorCompletionItem(
            label = simple,
            kind = if (asConstructor) "constructor" else "class",
            detail = fqn,
            insertText = if (asConstructor) "$simple(\$0)" else simple,
            isSnippet = asConstructor,
            sortText = "${sortGroup}_$simple",
            importLine = importLine,
            importText = importText
        )
    }

    private fun needsImport(fqn: String, parsed: JavaSourceContext.ParsedFile): Boolean {
        if (!fqn.contains('.')) return false
        val pkg = fqn.substringBeforeLast('.')
        if (pkg == "java.lang") return false
        if (pkg == parsed.packageName) return false
        if (fqn in parsed.imports) return false
        if (pkg in parsed.wildcardPackages) return false
        val classFqn = parsed.typeBinding?.readableName()?.let(::String)
        if (classFqn != null && fqn.startsWith("$classFqn.")) return false
        return true
    }

    private fun collectHierarchy(root: ReferenceBinding): List<ReferenceBinding> {
        val result = ArrayList<ReferenceBinding>()
        val visited = HashSet<ReferenceBinding>()
        val queue = ArrayDeque<ReferenceBinding>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (!visited.add(cur)) continue
            result.add(cur)
            cur.superclass()?.let { if (it.isValidBinding) queue.add(it) }
            cur.superInterfaces()?.forEach { if (it.isValidBinding) queue.add(it) }
        }
        return result
    }

    private fun lineColToOffset(content: String, line: Int, column: Int): Int {
        var curLine = 1
        var i = 0
        while (i < content.length && curLine < line) {
            if (content[i] == '\n') curLine++
            i++
        }
        return (i + (column - 1)).coerceIn(0, content.length)
    }
}
