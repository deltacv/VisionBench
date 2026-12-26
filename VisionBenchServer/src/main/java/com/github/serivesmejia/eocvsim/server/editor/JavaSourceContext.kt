/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.server.editor

import com.github.serivesmejia.eocvsim.pipeline.compiled.PipelineStandardFileManager
import org.eclipse.jdt.internal.compiler.ASTVisitor
import org.eclipse.jdt.internal.compiler.CompilationResult
import org.eclipse.jdt.internal.compiler.DefaultErrorHandlingPolicies
import org.eclipse.jdt.internal.compiler.ast.ASTNode
import org.eclipse.jdt.internal.compiler.ast.AbstractMethodDeclaration
import org.eclipse.jdt.internal.compiler.ast.CompilationUnitDeclaration
import org.eclipse.jdt.internal.compiler.ast.ForeachStatement
import org.eclipse.jdt.internal.compiler.ast.LocalDeclaration
import org.eclipse.jdt.internal.compiler.ast.TypeDeclaration
import org.eclipse.jdt.internal.compiler.batch.CompilationUnit
import org.eclipse.jdt.internal.compiler.batch.FileSystem
import org.eclipse.jdt.internal.compiler.env.AccessRestriction
import org.eclipse.jdt.internal.compiler.env.IBinaryType
import org.eclipse.jdt.internal.compiler.env.ICompilationUnit
import org.eclipse.jdt.internal.compiler.env.INameEnvironment
import org.eclipse.jdt.internal.compiler.env.ISourceType
import org.eclipse.jdt.internal.compiler.env.NameEnvironmentAnswer
import org.eclipse.jdt.internal.compiler.impl.CompilerOptions
import org.eclipse.jdt.internal.compiler.impl.ITypeRequestor
import org.eclipse.jdt.internal.compiler.lookup.BlockScope
import org.eclipse.jdt.internal.compiler.lookup.FieldBinding
import org.eclipse.jdt.internal.compiler.lookup.LookupEnvironment
import org.eclipse.jdt.internal.compiler.lookup.MethodBinding
import org.eclipse.jdt.internal.compiler.lookup.PackageBinding
import org.eclipse.jdt.internal.compiler.lookup.ReferenceBinding
import org.eclipse.jdt.internal.compiler.lookup.TypeBinding
import org.eclipse.jdt.internal.compiler.parser.Parser
import org.eclipse.jdt.internal.compiler.problem.DefaultProblemFactory
import org.eclipse.jdt.internal.compiler.problem.ProblemReporter
import java.io.File
import java.util.Locale

/**
 * Uses ECJ's [Parser] and [LookupEnvironment] to parse Java sources into an AST and resolve
 * types, hierarchy, fields, parameters, and local variables via ECJ bindings (no JVM reflection).
 */
object JavaSourceContext {

    data class ParsedFile(
        val packageName: String,
        val imports: List<String>,
        val wildcardPackages: List<String>,
        val className: String?,
        val typeBinding: ReferenceBinding?,
        val superBinding: ReferenceBinding?,
        val variables: Map<String, TypeBinding>,
        val lookupEnv: LookupEnvironment,
        val importInsertLine: Int = 1,
        val hasImports: Boolean = false
    )

    data class ResolvedType(
        val binding: TypeBinding,
        val isStatic: Boolean
    )

    private val compilerOptions: CompilerOptions by lazy {
        CompilerOptions(
            mapOf(
                CompilerOptions.OPTION_Source to CompilerOptions.VERSION_1_8,
                CompilerOptions.OPTION_TargetPlatform to CompilerOptions.VERSION_1_8,
                CompilerOptions.OPTION_Compliance to CompilerOptions.VERSION_1_8,
                CompilerOptions.OPTION_Encoding to "UTF-8"
            )
        )
    }

    private val nameEnvironment: FileSystem by lazy {
        val classpaths = ArrayList<FileSystem.Classpath>()

        val jreHome = System.getProperty("java.home")
        if (!jreHome.isNullOrBlank()) {
            runCatching { FileSystem.getJrtClasspath(jreHome, "UTF-8", null, null) }
                .getOrNull()?.let { classpaths.add(it) }
        }

        val cp = ArrayList<String>()
        PipelineStandardFileManager.classpath.forEach {
            if (it.exists()) cp.add(it.absolutePath)
        }
        for (entry in System.getProperty("java.class.path", "").split(File.pathSeparator)) {
            if (entry.isNotBlank() && File(entry).exists()) cp.add(entry)
        }
        for (entry in cp.distinct()) {
            runCatching { FileSystem.getClasspath(entry, "UTF-8", null) }
                .getOrNull()?.let { classpaths.add(it) }
        }

        object : FileSystem(classpaths.toTypedArray(), emptyArray(), false) {}
    }

    fun parse(
        content: String,
        cursorOffset: Int = content.length,
        workspaceDir: File? = null,
        filePath: String = "EditorBuffer.java"
    ): ParsedFile {
        val problemReporter = ProblemReporter(
            DefaultErrorHandlingPolicies.proceedWithAllProblems(),
            compilerOptions,
            DefaultProblemFactory(Locale.getDefault())
        )

        lateinit var lookupEnv: LookupEnvironment
        lateinit var parser: Parser
        val requestor = object : ITypeRequestor {
            override fun accept(binaryType: IBinaryType, packageBinding: PackageBinding, accessRestriction: AccessRestriction?) {
                lookupEnv.cacheBinaryType(binaryType, accessRestriction)
            }

            override fun accept(sourceUnit: ICompilationUnit, accessRestriction: AccessRestriction?) {
                val subResult = CompilationResult(sourceUnit, 0, 1, compilerOptions.maxProblemsPerUnit)
                val subUnit = parser.dietParse(sourceUnit, subResult)
                lookupEnv.buildTypeBindings(subUnit, accessRestriction)
                lookupEnv.completeTypeBindings(subUnit)
            }

            override fun accept(
                sourceTypes: Array<ISourceType>,
                packageBinding: PackageBinding,
                accessRestriction: AccessRestriction?
            ) {}
        }

        val env: INameEnvironment = if (workspaceDir != null && workspaceDir.exists()) {
            WorkspaceAwareNameEnvironment(nameEnvironment, workspaceDir, filePath)
        } else {
            nameEnvironment
        }

        lookupEnv = LookupEnvironment(requestor, compilerOptions, problemReporter, env)
        parser = Parser(problemReporter, false)

        val unit = CompilationUnit(content.toCharArray(), filePath.ifBlank { "EditorBuffer.java" }, "UTF-8")
        val result = CompilationResult(unit, 0, 1, compilerOptions.maxProblemsPerUnit)
        val parsedUnit: CompilationUnitDeclaration = parser.parse(unit, result)

        runCatching {
            lookupEnv.buildTypeBindings(parsedUnit, null)
            lookupEnv.completeTypeBindings()
            parsedUnit.scope?.faultInTypes()
            parsedUnit.resolve()
        }

        val pkg = parsedUnit.currentPackage?.tokens?.joinToString(".") { String(it) }.orEmpty()

        val imports = ArrayList<String>()
        val wildcards = ArrayList<String>()
        parsedUnit.imports?.forEach { imp ->
            val name = imp.tokens.joinToString(".") { String(it) }
            if ((imp.bits and ASTNode.OnDemand) != 0) wildcards.add(name) else imports.add(name)
        }

        val enclosingType = findEnclosingType(parsedUnit.types, cursorOffset)
        val className = enclosingType?.name?.let(::String)
        val typeBinding = enclosingType?.binding
        val superBinding = typeBinding?.superclass()
            ?: enclosingType?.superclass?.let { ref ->
                (ref.resolvedType as? ReferenceBinding)
                    ?: resolveTypeBinding(ref.typeName.joinToString(".") { String(it) }, pkg, imports, wildcards, lookupEnv, typeBinding)
            }

        val variables = LinkedHashMap<String, TypeBinding>()

        enclosingType?.fields?.forEach { field ->
            val fName = field.name?.let(::String) ?: return@forEach
            val fBinding = field.binding?.type
                ?: field.type?.resolvedType
                ?: field.type?.typeName?.joinToString(".") { String(it) }?.let {
                    resolveTypeBinding(it, pkg, imports, wildcards, lookupEnv, typeBinding)
                }
            if (fBinding != null && fBinding.isValidBinding) {
                variables[fName] = fBinding
            }
        }

        val enclosingMethod = findEnclosingMethod(enclosingType?.methods, cursorOffset)
        enclosingMethod?.arguments?.forEach { arg ->
            val aName = arg.name?.let(::String) ?: return@forEach
            val aBinding = arg.binding?.type
                ?: arg.type?.resolvedType
                ?: arg.type?.typeName?.joinToString(".") { String(it) }?.let {
                    resolveTypeBinding(it, pkg, imports, wildcards, lookupEnv, typeBinding)
                }
            if (aBinding != null && aBinding.isValidBinding) {
                variables[aName] = aBinding
            }
        }

        enclosingMethod?.traverse(object : ASTVisitor() {
            override fun visit(localDeclaration: LocalDeclaration, scope: BlockScope?): Boolean {
                if (localDeclaration.sourceStart <= cursorOffset) {
                    val lName = localDeclaration.name?.let(::String)
                    val lBinding = localDeclaration.binding?.type
                        ?: localDeclaration.type?.resolvedType
                        ?: localDeclaration.type?.typeName?.joinToString(".") { String(it) }?.let {
                            resolveTypeBinding(it, pkg, imports, wildcards, lookupEnv, typeBinding)
                        }
                    if (!lName.isNullOrBlank() && lBinding != null && lBinding.isValidBinding) {
                        variables[lName] = lBinding
                    }
                }
                return true
            }

            override fun visit(foreachStatement: ForeachStatement, scope: BlockScope?): Boolean {
                if (foreachStatement.sourceStart <= cursorOffset) {
                    val elem = foreachStatement.elementVariable
                    val eName = elem?.name?.let(::String)
                    val eBinding = elem?.binding?.type
                        ?: elem?.type?.resolvedType
                        ?: elem?.type?.typeName?.joinToString(".") { String(it) }?.let {
                            resolveTypeBinding(it, pkg, imports, wildcards, lookupEnv, typeBinding)
                        }
                    if (!eName.isNullOrBlank() && eBinding != null && eBinding.isValidBinding) {
                        variables[eName] = eBinding
                    }
                }
                return true
            }
        }, enclosingType?.scope)

        val lastImportEnd = parsedUnit.imports?.lastOrNull()?.declarationSourceEnd
        val pkgEnd = parsedUnit.currentPackage?.declarationSourceEnd
        val importInsertLine = when {
            lastImportEnd != null -> offsetToLine(content, lastImportEnd) + 1
            pkgEnd != null -> offsetToLine(content, pkgEnd) + 1
            else -> 1
        }
        val hasImports = !parsedUnit.imports.isNullOrEmpty()

        return ParsedFile(
            pkg, imports, wildcards, className, typeBinding, superBinding,
            variables, lookupEnv, importInsertLine, hasImports
        )
    }

    fun resolveExpressionType(expr: String, parsed: ParsedFile): ResolvedType? {
        val parts = splitMemberChain(expr)
        if (parts.isEmpty()) return null

        val first = parts[0].trim()
        var current: ResolvedType = when {
            first == "this" -> {
                val tb = parsed.typeBinding ?: parsed.superBinding
                tb?.let { ResolvedType(it, isStatic = false) }
            }
            first == "super" -> {
                parsed.superBinding?.let { ResolvedType(it, isStatic = false) }
            }
            first.contains('(') -> {
                val mName = first.substringBefore('(').trim()
                val owner = parsed.typeBinding ?: parsed.superBinding
                owner?.let { findMethodInHierarchy(it, mName, staticOnly = null)?.returnType }
                    ?.let { ResolvedType(it, isStatic = false) }
            }
            parsed.variables.containsKey(first) -> {
                ResolvedType(parsed.variables[first]!!, isStatic = false)
            }
            else -> {
                resolveTypeBinding(first, parsed.packageName, parsed.imports, parsed.wildcardPackages, parsed.lookupEnv, parsed.typeBinding)
                    ?.let { ResolvedType(it, isStatic = true) }
            }
        } ?: return null

        for (i in 1 until parts.size) {
            val segment = parts[i].trim()
            val prev = current
            val ref = prev.binding as? ReferenceBinding ?: return null
            current = if (segment.contains('(')) {
                val mName = segment.substringBefore('(').trim()
                findMethodInHierarchy(ref, mName, staticOnly = prev.isStatic)?.returnType
                    ?.let { ResolvedType(it, isStatic = false) }
            } else {
                findFieldInHierarchy(ref, segment)?.type
                    ?.let { ResolvedType(it, isStatic = false) }
            } ?: return null
        }

        return current
    }

    fun resolveTypeBinding(
        name: String,
        pkg: String,
        imports: List<String>,
        wildcards: List<String>,
        lookupEnv: LookupEnvironment,
        enclosingBinding: ReferenceBinding? = null
    ): ReferenceBinding? {
        var curOuter: ReferenceBinding? = enclosingBinding
        while (curOuter != null) {
            curOuter.memberTypes()?.firstOrNull { String(it.sourceName()) == name }?.let { return it }
            curOuter = curOuter.enclosingType()
        }
        if (name.contains('.')) {
            askForType(name, lookupEnv)?.let { return it }
        }
        imports.firstOrNull { it.endsWith(".$name") }?.let { fqn ->
            askForType(fqn, lookupEnv)?.let { return it }
        }
        for (wc in wildcards) {
            askForType("$wc.$name", lookupEnv)?.let { return it }
        }
        if (pkg.isNotEmpty()) {
            askForType("$pkg.$name", lookupEnv)?.let { return it }
        }
        for (common in ClasspathClassIndex.COMMON_PACKAGES) {
            askForType("$common.$name", lookupEnv)?.let { return it }
        }
        return null
    }

    private fun askForType(fqn: String, lookupEnv: LookupEnvironment): ReferenceBinding? {
        val compound = fqn.split('.').map { it.toCharArray() }.toTypedArray()
        return runCatching {
            lookupEnv.getType(compound)?.takeIf { it.isValidBinding }
        }.getOrNull()
    }

    private fun findMethodInHierarchy(
        root: ReferenceBinding,
        name: String,
        staticOnly: Boolean?
    ): MethodBinding? {
        val visited = HashSet<ReferenceBinding>()
        val queue = ArrayDeque<ReferenceBinding>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (!visited.add(cur)) continue
            cur.methods()?.firstOrNull { m ->
                String(m.selector) == name && (staticOnly == null || m.isStatic == staticOnly)
            }?.let { return it }
            cur.superclass()?.let { if (it.isValidBinding) queue.add(it) }
            cur.superInterfaces()?.forEach { if (it.isValidBinding) queue.add(it) }
        }
        return null
    }

    private fun findFieldInHierarchy(root: ReferenceBinding, name: String): FieldBinding? {
        val visited = HashSet<ReferenceBinding>()
        val queue = ArrayDeque<ReferenceBinding>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (!visited.add(cur)) continue
            cur.fields()?.firstOrNull { String(it.name) == name }?.let { return it }
            cur.superclass()?.let { if (it.isValidBinding) queue.add(it) }
            cur.superInterfaces()?.forEach { if (it.isValidBinding) queue.add(it) }
        }
        return null
    }

    private fun findEnclosingType(
        types: Array<TypeDeclaration>?,
        offset: Int,
        fallbackToFirst: Boolean = true
    ): TypeDeclaration? {
        if (types.isNullOrEmpty()) return null
        for (t in types) {
            if (offset in t.declarationSourceStart..t.declarationSourceEnd) {
                findEnclosingType(t.memberTypes, offset, fallbackToFirst = false)?.let { return it }
                return t
            }
        }
        return if (fallbackToFirst) types.firstOrNull() else null
    }

    private fun findEnclosingMethod(methods: Array<AbstractMethodDeclaration>?, offset: Int): AbstractMethodDeclaration? {
        if (methods.isNullOrEmpty()) return null
        return methods.firstOrNull { offset in it.declarationSourceStart..it.declarationSourceEnd }
    }

    private fun offsetToLine(content: String, offset: Int): Int {
        val clamped = offset.coerceIn(0, content.length)
        var line = 1
        for (i in 0 until clamped) {
            if (content[i] == '\n') line++
        }
        return line
    }

    private fun splitMemberChain(expr: String): List<String> {
        val parts = ArrayList<String>()
        val sb = StringBuilder()
        var depth = 0
        for (ch in expr) {
            when (ch) {
                '(' -> { depth++; sb.append(ch) }
                ')' -> { depth = (depth - 1).coerceAtLeast(0); sb.append(ch) }
                '.' -> if (depth == 0) {
                    parts.add(sb.toString())
                    sb.setLength(0)
                } else {
                    sb.append(ch)
                }
                else -> sb.append(ch)
            }
        }
        if (sb.isNotEmpty()) parts.add(sb.toString())
        return parts
    }

    private class WorkspaceAwareNameEnvironment(
        private val delegate: FileSystem,
        private val workspaceDir: File,
        activeFilePath: String
    ) : INameEnvironment {

        private val normalizedActive = activeFilePath.replace('\\', '/').trimStart('/')
        private val workspaceSources: Map<String, File> by lazy {
            val map = HashMap<String, File>()
            for ((_, fqn) in ClasspathClassIndex.findWorkspaceClasses(workspaceDir)) {
                val expectedRel = fqn.replace('.', '/') + ".java"
                val file = findJavaByFqn(fqn, expectedRel)
                if (file != null) {
                    val rel = workspaceDir.toPath().relativize(file.toPath()).toString().replace('\\', '/')
                    if (rel != normalizedActive) {
                        map[fqn] = file
                    }
                }
            }
            map
        }

        private val workspacePackages: Set<String> by lazy {
            workspaceSources.keys.mapNotNull { fqn ->
                val idx = fqn.lastIndexOf('.')
                if (idx > 0) fqn.substring(0, idx) else null
            }.toHashSet()
        }

        private fun findJavaByFqn(fqn: String, expectedRel: String): File? {
            val simple = fqn.substringAfterLast('.') + ".java"
            val ignored = setOf(".git", ".gradle", ".idea", ".vscode", "build", "out", "bin")
            return workspaceDir.walkTopDown()
                .onEnter { d -> d == workspaceDir || d.name !in ignored }
                .firstOrNull { it.isFile && (it.name == simple) && it.absolutePath.replace('\\', '/').endsWith(expectedRel) }
                ?: workspaceDir.walkTopDown()
                    .onEnter { d -> d == workspaceDir || d.name !in ignored }
                    .firstOrNull { it.isFile && it.name == simple }
        }

        override fun findType(compoundTypeName: Array<CharArray>): NameEnvironmentAnswer? {
            delegate.findType(compoundTypeName)?.let { return it }
            val fqn = compoundTypeName.joinToString(".") { String(it) }
            val file = workspaceSources[fqn] ?: return null
            val unit = CompilationUnit(file.readText().toCharArray(), file.absolutePath, "UTF-8")
            return NameEnvironmentAnswer(unit, null)
        }

        override fun findType(typeName: CharArray, packageName: Array<CharArray>): NameEnvironmentAnswer? {
            delegate.findType(typeName, packageName)?.let { return it }
            val pkg = packageName.joinToString(".") { String(it) }
            val fqn = if (pkg.isEmpty()) String(typeName) else "$pkg.${String(typeName)}"
            val file = workspaceSources[fqn] ?: return null
            val unit = CompilationUnit(file.readText().toCharArray(), file.absolutePath, "UTF-8")
            return NameEnvironmentAnswer(unit, null)
        }

        override fun isPackage(parentPackageName: Array<CharArray>?, packageName: CharArray): Boolean {
            if (delegate.isPackage(parentPackageName, packageName)) return true
            val parent = parentPackageName?.joinToString(".") { String(it) }.orEmpty()
            val full = if (parent.isEmpty()) String(packageName) else "$parent.${String(packageName)}"
            return workspacePackages.any { it == full || it.startsWith("$full.") }
        }

        override fun cleanup() {
            // delegate is shared and cached; do not close it per completion request
        }
    }
}
